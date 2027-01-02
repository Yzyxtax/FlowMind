package com.flowmind.app;

import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import com.flowmind.system.ApiModels.*;
import com.flowmind.engine.Workflow;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.system.Accounts;
import com.fasterxml.jackson.databind.JsonNode;
import java.security.*;
import java.nio.charset.StandardCharsets;
import org.springframework.transaction.annotation.Transactional;

@RestController
@Tag(name="应用发布与密钥")
@SecurityRequirement(name="loginToken")
@RequestMapping("/api/v1/apps/{appId}")
public class Releases {
    private final JdbcTemplate db;
    private final Accounts accounts;
    private final Workflow engine;
    private final ObjectMapper json;
    private static final SecureRandom RANDOM=new SecureRandom();
    static final String URL="/openapi/v1/chat-messages";

    public Releases(JdbcTemplate db,Accounts accounts,List<Workflow.Executor> beans,ObjectMapper json) {
        this.db=db;
        this.accounts=accounts;
        this.engine=new Workflow(beans);
        this.json=json;
    }

    public record PublishInput(@Schema(description="已保存草稿版本",example="1") @NotNull @PositiveOrZero Long canvasVersion) {}
    public record RollbackInput(@Schema(description="目标发布版本",example="1") @NotNull @Positive Integer releaseVersion) {}
    public record KeyInput(@Schema(description="密钥用途",example="业务服务端") @NotBlank @Size(max=100) String name) {}
    public record Issued(@Schema(description="仅签发时返回一次，请立即安全保存") String apiKey) {}
    public record Activation(@Schema(description="生效版本") int releaseVersion,
                             @Schema(description="服务端调用路径") String url,
                             @Schema(description="仅首次发布返回一次明文",nullable=true) String apiKey,
                             @Schema(description="即将停用的节点及时间") List<String> warnings) {}
    public record KeyInfo(@Schema(description="密钥 ID") String id,@Schema(description="用途") String name,
                          @Schema(description="展示前缀") String prefix,@Schema(description="每分钟限额") int qpm,
                          @Schema(description="是否已吊销") boolean revoked) {}
    public record Snapshot(@Schema(description="发布号") int releaseVersion,@Schema(description="源草稿版本") long canvasVersion,
                           @Schema(description="发布时间",format="date-time") String createdAt,
                           @Schema(description="当前依赖告警及阻断原因") List<String> issues) {}
    public record Overview(@Schema(description="生效版本，未发布为空",nullable=true) Integer active,
                           @Schema(description="当前草稿版本") long canvasVersion,
                           @Schema(description="草稿依赖问题") List<String> issues,
                           @Schema(description="历史快照，按发布号降序") List<Snapshot> history,
                           @Schema(description="应用密钥列表") List<KeyInfo> keys,
                           @Schema(description="服务端调用路径") String url) {}
    public static class ActivationResult extends Envelope<Activation> {}
    public static class OverviewResult extends Envelope<Overview> {}
    public static class IssuedResult extends Envelope<Issued> {}

    private Integer active(long app,long owner,boolean lock) {
        var rows=db.queryForList("select active_release_version from app where id=? and owner_id=? and not deleted"+
                (lock?" for update":""),Integer.class,app,owner);
        if(rows.isEmpty()) throw new Failure(40301,"应用不可访问");
        return rows.getFirst();
    }

    private List<String> dependencies(JsonNode canvas,long owner,boolean enforce) {
        return dependencies(canvas,owner,enforce,new HashMap<>());
    }

    private List<String> dependencies(JsonNode canvas,long owner,boolean enforce,Map<String,List<Map<String,Object>>> cache) {
        var issues=new ArrayList<String>();
        for(var node:canvas.path("nodes")) {
            boolean kb="knowledgeRetrieval".equals(node.path("type").asText());
            if(!kb && !java.util.Set.of("llm","parameterExtractor","questionClassifier").contains(node.path("type").asText())) continue;
            String id=node.path("config").path(kb?"kbId":"modelId").asText();
            String label=node.path("name").asText()+" ("+node.path("id").asText()+") ";
            String query=kb ? """
                    select b.migration_target_id is not null as migrating,m.enabled,m.disable_at,
                           m.disable_at<=clock_timestamp() as expired
                    from knowledge_base b join model_config m on m.id=b.embedding_model_id
                    where b.owner_id=? and not b.deleted and b.id::text=?
                    """ : """
                    select false as migrating,enabled,disable_at,disable_at<=clock_timestamp() as expired
                    from model_config where model_type='CHAT' and id::text=?
                    """;
            var rows=cache.computeIfAbsent((kb?"kb:":"model:")+id,ignored->
                    db.queryForList(query+(enforce?" for share":""),kb?new Object[]{owner,id}:new Object[]{id}));
            var row=rows.isEmpty()?null:rows.getFirst();
            String error=null;
            if(row==null) error=kb?"知识库不可访问":"聊天模型不可用";
            else if(Boolean.TRUE.equals(row.get("migrating"))) error="知识库迁移中，请等待";
            else if(!Boolean.TRUE.equals(row.get("enabled")) || Boolean.TRUE.equals(row.get("expired")))
                error=kb?"知识库已锁定，请迁移":"聊天模型已停用，请更换并重新发布";
            else if(row.get("disable_at")!=null) issues.add(label+"即将停用 "+row.get("disable_at"));
            if(error!=null) {
                if(enforce) throw new Failure(40901,label+error);
                issues.add(label+error);
            }
        }
        return issues;
    }

    @GetMapping("/releases")
    @Operation(operationId="listReleases",summary="查看应用发布历史与密钥",description="仅所有者。分别检查草稿和各快照当前依赖，不返回密钥明文。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=OverviewResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数或画布无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 请检查资源归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Result list(@Parameter(description="应用 ID",example="1900000000000000001") @PathVariable long appId,
                       @Parameter(description="仅返回草稿和生效快照状态，省略密钥及历史版本") @RequestParam(defaultValue="false") boolean summary) throws Exception {
        long owner=accounts.current();
        Integer current=active(appId,owner,false);
        var draft=db.queryForMap("select canvas_version,canvas_json::text as canvas from app_canvas where app_id=?",appId);
        var history=new ArrayList<Snapshot>();
        var cache=new HashMap<String,List<Map<String,Object>>>();
        for(var row:db.queryForList("""
                select release_version,source_canvas_version,created_at,canvas_json::text as canvas
                from app_release where app_id=? and (not ? or release_version=?) order by release_version desc
                """,appId,summary,current)) {
            history.add(new Snapshot((int)row.get("release_version"),(long)row.get("source_canvas_version"),
                    ((java.sql.Timestamp)row.get("created_at")).toInstant().toString(),
                    dependencies(json.readTree((String)row.get("canvas")),owner,false,cache)));
        }
        List<KeyInfo> keys=summary?List.of():db.query("""
                select id,name,key_prefix,qpm_limit,revoked_at is not null from app_api_key
                where app_id=? order by created_at desc
                """,(rs,i)->new KeyInfo(rs.getString(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getBoolean(5)),appId);
        return Result.ok(new Overview(current,(long)draft.get("canvas_version"),
                dependencies(json.readTree((String)draft.get("canvas")),owner,false,cache),history,keys,URL));
    }

    @PostMapping("/publish")
    @Transactional(rollbackFor=Exception.class)
    @Operation(operationId="publishApp",summary="发布已保存草稿",description="仅所有者。检查草稿版本和全部依赖，首次发布同时签发密钥。冲突请刷新。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=ActivationResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数或画布无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 请检查资源归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409",description="40901 请刷新版本或修复依赖后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result publish(@Parameter(description="应用 ID",example="1900000000000000001") @PathVariable long appId,@Valid @RequestBody PublishInput input) throws Exception {
        long owner=accounts.current();
        String source=db.queryForList("""
                select c.canvas_json::text from app_canvas c join app a on a.id=c.app_id
                where a.id=? and a.owner_id=? and not a.deleted and c.canvas_version=?
                """,String.class,appId,owner,input.canvasVersion()).stream().findFirst().orElse(null);
        if(source==null) {
            active(appId,owner,false);
            throw new Failure(40901,"请刷新草稿");
        }
        var canvas=json.readTree(source);
        engine.compiler.compile(canvas.deepCopy());
        Integer previous=active(appId,owner,true);
        if(db.queryForList("select id from app_canvas where app_id=? and canvas_version=? for update",
                Long.class,appId,input.canvasVersion()).isEmpty()) throw new Failure(40901,"请刷新草稿");
        var warnings=dependencies(canvas,owner,true);
        int version=db.queryForObject("select coalesce(max(release_version),0)+1 from app_release where app_id=?",Integer.class,appId);
        db.update("""
                insert into app_release(id,app_id,release_version,source_canvas_version,canvas_json,published_by)
                values(?,?,?,?,?::jsonb,?)
                """,IdWorker.getId(),appId,version,input.canvasVersion(),source,owner);
        return activate(appId,version,previous==null?issue(appId,"首次发布"):null,warnings);
    }

    @PostMapping("/rollback")
    @Transactional(rollbackFor=Exception.class)
    @Operation(operationId="rollbackApp",summary="切换生效版本",description="仅所有者。重新检查目标依赖，只切换本应用的指针，保留草稿与密钥。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=ActivationResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数或画布无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 请检查资源归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409",description="40901 请刷新版本或修复依赖后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result rollback(@Parameter(description="应用 ID",example="1900000000000000001") @PathVariable long appId,@Valid @RequestBody RollbackInput input) throws Exception {
        long owner=accounts.current();
        active(appId,owner,true);
        var rows=db.queryForList("select canvas_json::text from app_release where app_id=? and release_version=?",
                String.class,appId,input.releaseVersion());
        if(rows.isEmpty()) throw new Failure(40301,"版本不可访问");
        var canvas=json.readTree(rows.getFirst());
        engine.compiler.compile(canvas.deepCopy());
        return activate(appId,input.releaseVersion(),null,dependencies(canvas,owner,true));
    }

    private Result activate(long app,int version,String key,List<String> warnings) {
        db.update("update app set active_release_version=?,updated_at=now() where id=?",version,app);
        return Result.ok(new Activation(version,URL,key,warnings));
    }

    static byte[] digest(String key) {
        try { return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)); }
        catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private String issue(long app,String name) {
        byte[] bytes=new byte[32];
        RANDOM.nextBytes(bytes);
        String key="fm_"+Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("insert into app_api_key(id,app_id,name,key_prefix,key_digest) values(?,?,?,?,?)",
                IdWorker.getId(),app,name,key.substring(0,11),digest(key));
        return key;
    }

    @PostMapping("/keys")
    @Transactional
    @Operation(operationId="issueAppKey",summary="增发应用密钥",description="仅已发布应用的所有者。明文仅返回本次，默认每分钟 60 次。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=IssuedResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数或画布无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 请检查资源归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409",description="40901 请刷新版本或修复依赖后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result createKey(@Parameter(description="应用 ID",example="1900000000000000001") @PathVariable long appId,@Valid @RequestBody KeyInput input) {
        if(active(appId,accounts.current(),true)==null) throw new Failure(40901,"请先发布应用");
        return Result.ok(new Issued(issue(appId,input.name())));
    }

    @DeleteMapping("/keys/{keyId}")
    @Transactional
    @Operation(operationId="revokeAppKey",summary="吊销应用密钥",description="仅所有者。立即拒绝该密钥的新请求，不影响其他密钥。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=EmptyResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数或画布无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 请检查资源归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result revoke(@Parameter(description="应用 ID",example="1900000000000000001") @PathVariable long appId,
                         @Parameter(description="密钥 ID") @PathVariable long keyId) {
        active(appId,accounts.current(),true);
        if(db.update("update app_api_key set revoked_at=now(),updated_at=now() where app_id=? and id=? and revoked_at is null",appId,keyId)==0)
            throw new Failure(40301,"密钥不可用");
        return Result.ok(null);
    }
}
