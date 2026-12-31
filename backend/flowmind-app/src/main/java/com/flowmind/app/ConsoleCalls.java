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
@RequestMapping("/api/v1/apps/{appId}/call-test")
public class ConsoleCalls {
    private final Accounts accounts;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ChatController chat;

    public ConsoleCalls(Accounts accounts,JdbcTemplate db,ObjectMapper json,ChatController chat){
        this.accounts=accounts;
        this.db=db;
        this.json=json;
        this.chat=chat;
    }

    public record FieldSpec(@Schema(description="变量名",example="question") String name,
            @Schema(description="输入类型",allowableValues={"string","number","boolean","object","array"}) String type,
            @Schema(description="是否必填") boolean required,@Schema(description="留空时有默认值") boolean hasDefault,
            @Schema(description="公开的非敏感标量默认值，其余不返回",nullable=true) Object defaultValue){}
    public record CallForm(@Schema(description="当前生效版本") int releaseVersion,
            @Schema(description="开始节点变量") List<FieldSpec> variables){}
    public static class FormResult extends Envelope<CallForm>{}
    public record ConsoleInput(@NotNull @Positive @Schema(description="表单对应的发布版本",example="1") Integer expectedReleaseVersion,
            @NotNull @Schema(description="开始变量，保留 JSON 类型",type="object",example="{\"question\":\"你好\"}") ObjectNode inputs,
            @NotNull @Pattern(regexp="blocking|streaming") @Schema(description="响应方式",allowableValues={"blocking","streaming"}) String responseMode){}

    private Map<String,Object> snapshot(long appId,long owner){
        var rows=db.queryForList("""
            select a.id as app,a.name,a.owner_id,r.release_version,r.canvas_json::text as canvas,60 as qpm_limit
            from app a join sys_user u on u.id=a.owner_id and u.enabled and not u.deleted
            left join app_release r on r.app_id=a.id and r.release_version=a.active_release_version
            where a.id=? and a.owner_id=? and not a.deleted
            """,appId,owner);
        if(rows.isEmpty())throw new Failure(40301,"应用不可访问");
        if(rows.getFirst().get("release_version")==null)throw new Failure(40901,"请先发布应用");
        return rows.getFirst();
    }

    @GetMapping
    @Operation(tags="线上调用测试",operationId="getConsoleCallForm",summary="读取线上输入表单",description="仅应用所有者可读取当前发布快照的开始变量，未发布不可测试。")
    @ApiResponse(responseCode="200",description="当前生效版本和输入表单",content=@Content(mediaType="application/json",schema=@Schema(implementation=FormResult.class)))
    @ApiResponse(responseCode="400",description="40001 输入格式有误，请核对参数",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 应用不可访问或临时授权失效",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409",description="40901 未发布或版本已变，请刷新表单",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务暂时不可用",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result form(@Parameter(description="应用 ID",example="1987654321000000002") @PathVariable long appId) throws Exception {
        var row=snapshot(appId,accounts.current());
        var fields=new ArrayList<FieldSpec>();
        for(var n:json.readTree((String)row.get("canvas")).path("nodes"))if("start".equals(n.path("type").asText())){
            for(var v:n.path("config").path("variables")){
                String name=v.path("name").asText();
                var d=v.path("defaultValue");
                boolean visible=(d.isBoolean()||d.isNumber())&&!name.matches("(?i).*(password|secret|key|token|authorization|cookie).*");
                fields.add(new FieldSpec(name,v.path("type").asText(),v.path("required").asBoolean(),
                        v.has("defaultValue"),visible?d:null));
            }
        }
        return Result.ok(new CallForm((int)row.get("release_version"),fields));
    }

    // Process-local capability. Never serialized, persisted or accepted from a client.
    static final class Permit {
        private final long owner,app,issued;
        private final int version;
        private final ConsoleInput request;
        private boolean consumed;
        Permit(long owner,long app,ConsoleInput request,long now){
            this.owner=owner;this.app=app;this.request=request;this.version=request.expectedReleaseVersion();issued=now;
        }
        synchronized void consume(long user,long id,int release,ConsoleInput input,long now){
            if(consumed||user!=owner||app!=id||release!=version||request!=input||now-issued>=30_000_000_000L)
                throw new Failure(40301,"临时授权已失效，请重新核对后发送");
            consumed=true;
        }
    }

    @PostMapping
    @Operation(tags="线上调用测试",operationId="runConsoleCall",summary="测试当前生效版本",description="仅应用所有者主动发送。固定发布快照，凭据仅在服务端单次使用。可能产生费用和外部操作，断流不重发。")
    @ApiResponse(responseCode="200",description="阻塞返回 answer 和 traceId。SSE 为 workflowStarted(traceId)、可选 textChunk(text)、workflowFinished(traceId,result.answer,durationMs) 或 workflowFailed(traceId,code,message)。",
        content={@Content(mediaType="application/json",schema=@Schema(implementation=ChatController.ChatResult.class)),@Content(mediaType="text/event-stream",schema=@Schema(type="string"))})
    @ApiResponse(responseCode="400",description="40001 输入格式有误，请核对参数",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 应用不可访问或临时授权失效",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409",description="40901 未发布或版本已变，请刷新表单",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="429",description="42901 调用过于频繁，请稍后再试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务暂时不可用",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="503",description="50301 执行失败，请凭 traceId 核对日志",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Object send(@Parameter(description="应用 ID",example="1987654321000000002") @PathVariable long appId,
                       @Valid @RequestBody ConsoleInput request) throws Exception {
        long owner=accounts.current();
        var permit=new Permit(owner,appId,request,System.nanoTime());
        var row=snapshot(appId,owner);
        int version=(int)row.get("release_version");
        if(version!=request.expectedReleaseVersion())throw new Failure(40901,"线上版本已变化，请刷新表单并重新核对");
        permit.consume(owner,appId,version,request,System.nanoTime());
        return chat.execute(row,null,new ChatController.ChatInput(request.inputs(),request.responseMode()));
    }
}
