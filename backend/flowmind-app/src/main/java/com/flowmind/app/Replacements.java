package com.flowmind.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import com.flowmind.system.Accounts;
import com.flowmind.system.ApiModels.*;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@SecurityRequirement(name="loginToken")
@RequestMapping("/api/v1/apps/model-replacements")
public class Replacements {
    private final Accounts accounts;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Applications apps;
    private final com.flowmind.engine.Workflow engine;
    private final org.springframework.beans.factory.ObjectProvider<org.springframework.transaction.PlatformTransactionManager> managers;
    public Replacements(Accounts accounts,JdbcTemplate db,ObjectMapper json,Applications apps,
            List<com.flowmind.engine.Workflow.Executor> beans,org.springframework.beans.factory.ObjectProvider<org.springframework.transaction.PlatformTransactionManager> managers){
        this.accounts=accounts;this.db=db;this.json=json;this.apps=apps;
        engine=new com.flowmind.engine.Workflow(beans);this.managers=managers;
    }

    public record Scope(@Schema(description="重新预览的本人应用 ID，空数组查全部") @NotNull List<@NotBlank String> appIds){}
    public record Binding(@Schema(description="节点 ID") String nodeId,@Schema(description="节点名称") String name,
        @Schema(description="受影响的聊天配置 ID") String sourceId,@Schema(description="原模型名称") String source,
        @Schema(description="温度",nullable=true) Double temperature,@Schema(description="输出上限",nullable=true) Integer maxTokens){}
    public record Preview(@Schema(description="应用 ID") String appId,@Schema(description="应用名称") String name,
        @Schema(description="草稿版本") long canvasVersion,@Schema(description="可勾选草稿节点") List<Binding> nodes,
        @Schema(description="只读线上引用的失效或计划停用模型 ID") List<String> liveSources){}
    public record Selection(@Schema(description="本人应用 ID",example="123") @NotBlank String appId,
        @Schema(description="预览时的版本") @NotNull @PositiveOrZero Long canvasVersion,
        @Schema(description="明确选中的节点 ID") @NotEmpty List<@NotBlank String> nodeIds){}
    public record Batch(@Schema(description="原聊天配置 ID",example="101") @NotBlank String sourceId,
        @Schema(description="正常启用的目标聊天配置 ID",example="102") @NotBlank String targetId,
        @Schema(description="每个应用仅提交一次") @NotEmpty List<@Valid @NotNull Selection> applications){}
    public record Outcome(@Schema(description="应用 ID") String appId,@Schema(description="是否已保存") boolean success,
        @Schema(description="成功后的版本，失败为空",nullable=true) Long canvasVersion,@Schema(description="处理结果") String message){}
    public static class PreviewList extends Envelope<List<Preview>>{}
    public static class OutcomeList extends Envelope<List<Outcome>>{}

    @PostMapping("/preview")
    @Operation(tags="批量修复",operationId="previewModelReplacements",summary="预览受影响的聊天节点",description="仅查看本人应用。返回草稿版本、可选绑定及只读线上引用，目标从可用聊天模型中选择。")
    @ApiResponse(responseCode="200",description="本人应用的受影响节点",content=@Content(mediaType="application/json",schema=@Schema(implementation=PreviewList.class)))
    @ApiResponse(responseCode="400",description="40001 请检查模型及应用选择",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，核对草稿版本后再操作",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result preview(@Valid @RequestBody Scope scope){
        long owner=accounts.current();
        Set<String> ids=new HashSet<>(scope.appIds());
        var groups=new LinkedHashMap<String,Preview>();
        db.query("""
            select a.id::text as app,a.name,c.canvas_version,b.live,n->>'id' as node,n->>'name' as label,
                   m.id::text as model,m.name as source,n#>>'{config,temperature}' as temperature,n#>>'{config,maxTokens}' as tokens
            from app a join app_canvas c on c.app_id=a.id
            left join app_release r on r.app_id=a.id and r.release_version=a.active_release_version
            cross join lateral (values(false,c.canvas_json),(true,r.canvas_json)) b(live,canvas)
            cross join lateral jsonb_array_elements(b.canvas->'nodes') n
            join model_config m on m.id::text=n#>>'{config,modelId}'
            where a.owner_id=? and not a.deleted and n->>'type' in ('llm','parameterExtractor','questionClassifier') and m.model_type='CHAT'
              and (not m.enabled or m.disable_at is not null)
            order by a.id,b.live,node
            """,(org.springframework.jdbc.core.RowCallbackHandler) rs->{
                String id=rs.getString("app");
                if(!ids.isEmpty()&&!ids.contains(id))return;
                var group=groups.get(id);
                if(group==null){
                    group=new Preview(id,rs.getString("name"),rs.getLong("canvas_version"),new ArrayList<>(),new ArrayList<>());
                    groups.put(id,group);
                }
                String model=rs.getString("model");
                if(rs.getBoolean("live")){
                    if(!group.liveSources().contains(model))group.liveSources().add(model);
                }else group.nodes().add(new Binding(rs.getString("node"),rs.getString("label"),model,rs.getString("source"),
                    rs.getString("temperature")==null?null:rs.getDouble("temperature"),
                    rs.getString("tokens")==null?null:rs.getInt("tokens")));
            },owner);
        return Result.ok(List.copyOf(groups.values()));
    }

    @PostMapping("/apply")
    @Operation(tags="批量修复",operationId="applyModelReplacements",summary="逐应用替换指定草稿绑定",description="仅本人草稿。每应用独立事务，版本冲突、权限、参数或节点错误整份不写，失败项重新预览。不会发布。")
    @ApiResponse(responseCode="200",description="逐应用结果，包括冲突和部分成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=OutcomeList.class)))
    @ApiResponse(responseCode="400",description="40001 请检查模型及应用选择",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，核对草稿版本后再操作",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result apply(@Valid @RequestBody Batch batch){
        long owner=accounts.current();
        var ids=new HashSet<String>();
        if(batch.sourceId().equals(batch.targetId()))throw new Failure(40001,"请选择其他目标模型");
        for(var s:batch.applications())if(!ids.add(s.appId())||!s.appId().matches("[1-9][0-9]{0,18}")||
                new HashSet<>(s.nodeIds()).size()!=s.nodeIds().size())throw new Failure(40001,"请检查应用与节点选择");
        var transaction=new org.springframework.transaction.support.TransactionTemplate(managers.getObject());
        transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var results=new ArrayList<Outcome>();
        for(var s:batch.applications()){
            try{
                transaction.executeWithoutResult(status->replace(owner,s,batch));
                results.add(new Outcome(s.appId(),true,s.canvasVersion()+1,"已更新草稿，线上版本未变"));
            }catch(Failure e){
                results.add(new Outcome(s.appId(),false,null,e.getMessage()));
            }catch(RuntimeException e){
                results.add(new Outcome(s.appId(),false,null,"保存异常，请重新核对草稿"));
            }
        }
        return Result.ok(results);
    }

    private void replace(long owner,Selection selection,Batch batch){
        var rows=db.queryForList("""
            select c.canvas_version,c.canvas_json::text as canvas from app a join app_canvas c on c.app_id=a.id
            where a.id::text=? and a.owner_id=? and not a.deleted for update of a,c
            """,selection.appId(),owner);
        if(rows.isEmpty())throw new Failure(40301,"应用不可访问");
        var row=rows.getFirst();
        if(((Number)row.get("canvas_version")).longValue()!=selection.canvasVersion())throw new Failure(40901,"草稿已变化，请重新预览");
        if(db.queryForList("""
            select id from model_config where id::text=? and model_type='CHAT'
            and (not enabled or disable_at is not null) for share
            """,Long.class,batch.sourceId()).isEmpty())throw new Failure(40901,"原模型状态已变化，请重新预览");
        JsonNode canvas;
        try{canvas=json.readTree((String)row.get("canvas"));}
        catch(java.io.IOException e){throw new Failure(40001,"草稿格式错误");}
        var remaining=new HashSet<>(selection.nodeIds());
        for(var n:canvas.path("nodes"))if(remaining.remove(n.path("id").asText())){
            if(!java.util.Set.of("llm","parameterExtractor","questionClassifier").contains(n.path("type").asText())||!batch.sourceId().equals(n.at("/config/modelId").asText()))
                throw new Failure(40901,"节点绑定已变化，请重新预览");
            ((ObjectNode)n.get("config")).put("modelId",batch.targetId());
        }
        if(!remaining.isEmpty())throw new Failure(40901,"节点不存在，请重新预览");
        engine.compiler.compile(canvas.deepCopy());
        apps.save(Long.parseLong(selection.appId()),new Applications.Draft(selection.canvasVersion(),canvas));
    }
}
