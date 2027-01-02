package com.flowmind.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.*;
import com.flowmind.system.Accounts;
import com.flowmind.system.ApiModels.*;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
@Tag(name="工作流调试")
@SecurityRequirement(name="loginToken")
public class DebugController {
    private final Accounts accounts;
    private final JdbcTemplate db;
    private final Workflow engine;
    private final ObjectMapper json;

    public DebugController(Accounts accounts,JdbcTemplate db,List<Workflow.Executor> beans,ObjectMapper json) {
        this.accounts=accounts;
        this.db=db;
        this.engine=new Workflow(beans);
        if (!beans.stream().map(b->b.getClass().getAnnotation(Workflow.NodeType.class).value()).toList()
                .containsAll(List.of("templateTransform","jsonParse","parameterExtractor","questionClassifier","ifElse","variableAggregator","httpRequest","knowledgeRetrieval")))
            throw new IllegalStateException("缺少内置节点");
        this.json=json;
    }

    public static class Request {
        @Schema(description="加载时的草稿基线，不能高于当前版本",example="1",minimum="0")
        @NotNull @PositiveOrZero public Long canvasVersion;
        @Schema(description="开始节点声明的变量对象",type="object",example="{\"query\":\"你好\"}")
        @NotNull public ObjectNode inputs;
        // Jackson leaves an omitted field unset and maps explicit JSON null to NullNode.
        @Schema(description="可选的完整当前画布，不能为 null。省略时执行指定版本的已保存草稿。",
                implementation=AppModels.Canvas.class,requiredMode=Schema.RequiredMode.NOT_REQUIRED)
        public JsonNode canvas;
    }
    public record NodeTrace(@Schema(description="节点标识") String nodeId,@Schema(description="节点类型") String type,
                            @Schema(description="节点终态",allowableValues={"SUCCEEDED","FAILED","SKIPPED","CANCELLED"}) String status,@Schema(description="耗时毫秒，跳过为 0") long durationMs,
                            @Schema(description="失败分类",nullable=true) String code,
                            @Schema(description="模型节点报告的用量",nullable=true) Long totalTokens) {}
    public record Trace(@Schema(description="运行标识") String traceId,@Schema(description="应用 ID") String appId,
                        @Schema(description="调试基线版本",nullable=true) Long canvasVersion,
                        @Schema(description="是否为临时画布，正式调用恒为 false") boolean debugLocal,
                        @Schema(description="正式调用版本",nullable=true) Integer releaseVersion,
                        @Schema(description="执行来源",allowableValues={"DEBUG","API","CONSOLE"}) String runType,
                        @Schema(description="应用名称") String appName,
                        @Schema(description="开始时间",format="date-time") String startedAt,
                        @Schema(description="调用密钥 ID",nullable=true) String apiKeyId,@Schema(description="执行状态") String status,
                        @Schema(description="总耗时毫秒",nullable=true) Long durationMs,
                        @Schema(description="错误分类",nullable=true) String code,
                        @Schema(description="供应商报告的总用量，未知时为空",nullable=true) Long totalTokens,
                        @Schema(description="按执行顺序排列的已记录节点") List<NodeTrace> nodes) {}
    public static class TraceResult extends Envelope<Trace> {}

    @PostMapping("/apps/{appId}/debug/run")
    @Operation(operationId="debugWorkflow",summary="试运行工作流",description="仅应用所有者。提供 canvas 时仅执行本次画布，允许旧基线，校验新增绑定，不保存。省略时要求版本一致。建连前校验草稿版本、图、分支作用域、聚合入边及输入，冲突请重新加载。总时限 60 秒，断连取消。HTTP 限管理员允许的公网 HTTPS，最长 30 秒，不跟随重定向、不重试。")
    @ApiResponse(responseCode="200",description="每帧 event 为事件名，data 为单行 JSON。workflowStarted(traceId)，nodeStarted(nodeId,status)，textChunk(nodeId,text)，nodeFinished(nodeId,status,durationMs)，成功附 outputs（条件 conditionResult、HTTP status/body、聚合 merged），失败附 code。SKIPPED 仅有结束事件，耗时 0。最终 workflowFinished(traceId,result.answer,durationMs) 或 workflowFailed(traceId,code,message)。HTTP_TARGET_DENIED 检查允许列表与地址，HTTP_TIMEOUT 检查服务耗时，NO_AGGREGATE_VALUE 检查激活入边字段。",
            content=@Content(mediaType="text/event-stream",schema=@Schema(type="string")))
    @ApiResponse(responseCode="400",description="40001 参数、画布或输入无效，请修正后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 资源不存在或无权访问，请检查归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409",description="40901 未提交画布时版本不匹配，或提交了未来版本，请重新读取版本",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 系统错误，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public SseEmitter run(@Parameter(description="应用 ID",example="1900000000000000001") @PathVariable long appId,
                          @Valid @RequestBody Request request) throws Exception {
        long owner=accounts.current();
        var rows=db.queryForList("""
                select a.name,c.canvas_version,c.canvas_json::text as canvas,c.canvas_json=?::jsonb as same
                from app a join app_canvas c on a.id=c.app_id
                where a.id=? and a.owner_id=? and not a.deleted
                """,request.canvas==null?null:request.canvas.toString(),appId,owner);
        if (rows.isEmpty()) throw new Failure(40301,"应用不可访问");
        var row=rows.getFirst();
        long current=(Long)row.get("canvas_version");
        boolean supplied=request.canvas!=null;
        if(request.canvasVersion>current || (!supplied && request.canvasVersion!=current))
            throw new Failure(40901,"请刷新草稿");
        String saved=(String)row.get("canvas");
        boolean local=supplied && (request.canvasVersion!=current || !Boolean.TRUE.equals(row.get("same")));
        JsonNode canvas=supplied?request.canvas.deepCopy():json.readTree(saved);
        if(supplied) {
            CanvasChecks.validate(canvas);
            if(local) CanvasChecks.bindings(db,owner,canvas,saved);
        }
        var steps=engine.compiler.compile(canvas);
        var input=GraphCompiler.inputs(steps.getFirst(),request.inputs);
        // Never trust an owner supplied by the canvas.
        for(var step:steps) if(step.type().equals("knowledgeRetrieval"))
            ((com.fasterxml.jackson.databind.node.ObjectNode)step.config()).put("ownerId",owner);
        return new DebugRun(db,steps,appId,owner,(String)row.get("name"),request.canvasVersion,local).start(engine,input);
    }

    public record RunSummary(@Schema(description="运行标识") String traceId,
                             @Schema(description="来源",allowableValues={"DEBUG","API","CONSOLE"}) String runType,
                             @Schema(description="草稿基线或发布版本") long version,
                             @Schema(description="开始时间",format="date-time") String startedAt,
                             @Schema(description="运行状态") String status,
                             @Schema(description="耗时毫秒",nullable=true) Long durationMs,
                             @Schema(description="错误分类",nullable=true) String code,
                             @Schema(description="是否为临时画布，正式调用恒为 false") boolean debugLocal) {}
    public static class RunsResult extends Envelope<List<RunSummary>> {}

    @GetMapping("/logs")
    @Operation(tags="运行日志",operationId="listWorkflowRuns",summary="按应用查询运行日志",description="仅应用所有者。按时间倒序，每页 20 条，包含试运行和正式调用，debugLocal 为 true 时版本仅表示临时画布基线。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(mediaType="application/json",schema=@Schema(implementation=RunsResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数或画布无效，请修正输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 请检查资源归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result logs(@Parameter(description="应用 ID") @RequestParam long appId,
                       @Parameter(description="页码，从 1 开始") @RequestParam(defaultValue="1") int page) {
        if(page<1) throw new Failure(40001,"页码无效");
        long owner=accounts.current();
        if(db.queryForList("select id from app where id=? and owner_id=? and not deleted",Long.class,appId,owner).isEmpty())
            throw new Failure(40301,"应用不可访问");
        return Result.ok(db.query("""
                select trace_id,run_type,coalesce(canvas_version,release_version),started_at,status,duration_ms,error_code,debug_local
                from workflow_run where app_id=? and owner_id=? order by started_at desc,id desc limit 20 offset ?
                """,(rs,i)->new RunSummary(rs.getString(1),rs.getString(2),rs.getLong(3),
                rs.getTimestamp(4).toInstant().toString(),rs.getString(5),rs.getObject(6,Long.class),rs.getString(7),rs.getBoolean(8)),
                appId,owner,(page-1)*20L));
    }

    @GetMapping("/logs/traces/{traceId}")
    @Operation(operationId="getDebugTrace",summary="查询调试及正式调用轨迹",description="仅所属应用所有者可查，按顺序返回最近 7 天节点终态。运行摘要保留 30 天。运行中记录可能尚不完整。debugLocal 为 true 时仅记录临时画布基线。")
    @ApiResponse(responseCode="200",description="执行摘要及节点列表",content=@Content(mediaType="application/json",schema=@Schema(implementation=TraceResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 资源不存在或无权访问，请检查归属",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 系统错误，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result trace(@Parameter(description="workflowStarted 中的运行标识") @PathVariable String traceId) {
        var rows=db.queryForList("""
                select r.* from workflow_run r join app a on a.id=r.app_id and a.owner_id=r.owner_id
                where r.trace_id=? and r.owner_id=? and not a.deleted
                """,traceId,accounts.current());
        if (rows.isEmpty()) throw new Failure(40301,"轨迹不可访问");
        var row=rows.getFirst();
        var nodes=db.query("""
                select node_id,node_type,status,duration_ms,error_code,(usage->>'totalTokens')::bigint from workflow_node_run
                where run_id=? order by sequence_no
                """,(rs,i)->new NodeTrace(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getString(5),rs.getObject(6,Long.class)),row.get("id"));
        return Result.ok(new Trace(traceId,row.get("app_id").toString(),(Long)row.get("canvas_version"),(Boolean)row.get("debug_local"),
                (Integer)row.get("release_version"),(String)row.get("run_type"),(String)row.get("app_name"),
                ((java.sql.Timestamp)row.get("started_at")).toInstant().toString(),Objects.toString(row.get("api_key_id"),null),
                (String)row.get("status"),(Long)row.get("duration_ms"),(String)row.get("error_code"),
                (Long)row.get("total_tokens"),nodes));
    }
}
