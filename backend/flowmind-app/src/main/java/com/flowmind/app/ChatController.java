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
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.engine.GraphCompiler;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.ResponseEntity;

@RestController
@Tag(name="外部应用调用")
@SecurityRequirement(name="appKey")
public class ChatController {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final Workflow engine;
    private final ObjectMapper json;
    private static final DefaultRedisScript<Long> COUNT=new DefaultRedisScript<>("""
            local count=redis.call('INCR',KEYS[1])
            if count==1 then redis.call('EXPIRE',KEYS[1],60) end
            return count
            """,Long.class);

    public ChatController(JdbcTemplate db,StringRedisTemplate redis,List<Workflow.Executor> beans,ObjectMapper json) {
        this.db=db;
        this.redis=redis;
        this.engine=new Workflow(beans);
        this.json=json;
    }

    public record ChatInput(@Schema(description="开始节点输入",type="object",example="{\"query\":\"你好\"}") @NotNull ObjectNode inputs,
                            @Schema(description="响应模式",allowableValues={"blocking","streaming"}) @NotNull @Pattern(regexp="blocking|streaming") String responseMode) {}
    public record ChatAnswer(@Schema(description="完整回答") String answer) {}
    public static class ChatResult extends Envelope<ChatAnswer> {}

    // Run before request validation so even JSON errors declare UTF-8 for legacy HTTP clients.
    @ModelAttribute
    void responseEncoding(jakarta.servlet.http.HttpServletResponse response) {
        response.setCharacterEncoding(java.nio.charset.StandardCharsets.UTF_8.name());
    }

    @PostMapping(Releases.URL)
    @Operation(operationId="chatMessages",summary="调用已发布应用",description="服务端使用 Bearer 应用密钥。JSON 与 SSE 响应均显式声明 UTF-8。按密钥限流并固定当前版本，断连后继续执行。仅结束节点直接引用的模型文本可逐块输出。")
    @ApiResponse(responseCode="200",description="阻塞返回完整回答。SSE 每帧为 event 和单行 JSON data，依次为 workflowStarted(traceId)、零至多个 textChunk(text)、workflowFinished(traceId,result.answer,durationMs) 或 workflowFailed(traceId,code,message)。",
            content={@Content(mediaType="application/json",schema=@Schema(implementation=ChatResult.class)),
                     @Content(mediaType="text/event-stream",schema=@Schema(type="string"))})
    @ApiResponse(responseCode="400",description="40001 参数无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 请检查应用密钥及发布状态",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="429",description="42901 超出密钥限额，稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="503",description="50301 服务不可用，请凭 traceId 联系所有者",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Object chat(@Parameter(hidden=true) @RequestHeader(value="Authorization",defaultValue="") String auth,
                       @Valid @RequestBody ChatInput request) throws Exception {
        if(!auth.matches("(?i:Bearer) fm_[A-Za-z0-9_-]{43}")) throw new Failure(40101,"应用密钥无效");
        var rows=db.queryForList("""
                select k.id,k.qpm_limit,a.id as app,a.name,a.owner_id,r.release_version,r.canvas_json::text as canvas
                from app_api_key k join app a on a.id=k.app_id
                join sys_user u on u.id=a.owner_id and u.enabled and not u.deleted
                join app_release r on r.app_id=a.id and r.release_version=a.active_release_version
                where k.key_digest=? and k.revoked_at is null and not a.deleted
                """,Releases.digest(auth.substring(7)));
        if(rows.isEmpty()) throw new Failure(40101,"应用密钥无效");
        var row=rows.getFirst();
        return execute(row,(long)row.get("id"),request);
    }

    Object execute(Map<String,Object> row,Long key,ChatInput request) throws Exception {
        long owner=(long)row.get("owner_id");
        String counter=key==null?"flowmind:console:"+owner+":"+row.get("app"):"flowmind:chat:"+key;
        Long count=redis.execute(COUNT,List.of(counter));
        if(count==null || count>(int)row.get("qpm_limit")) throw new Failure(42901,"请求过于频繁，请稍后重试");
        List<GraphCompiler.Step> steps;
        try { steps=engine.compiler.compile(json.readTree((String)row.get("canvas"))); }
        catch(Failure e) { throw new Failure(50301,"服务暂时不可用"); }
        ObjectNode input;
        try { input=GraphCompiler.inputs(steps.getFirst(),request.inputs()); }
        catch(Failure e) { throw new Failure(40001,"输入参数无效"); }
        for(var step:steps) if(step.type().equals("knowledgeRetrieval"))
            ((ObjectNode)step.config()).put("ownerId",owner);
        boolean streaming=request.responseMode().equals("streaming");
        var run=new DebugRun(db,steps,(long)row.get("app"),owner,(String)row.get("name"),(int)row.get("release_version"),key,streaming,key==null);
        var emitter=run.start(engine,input);
        if(streaming) return emitter;
        Result response=run.awaitResult();
        return ResponseEntity.status(response.code()==0?200:503).body(response);
    }
}
