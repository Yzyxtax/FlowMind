package com.flowmind.app;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import com.flowmind.system.ApiModels.*;
import com.flowmind.app.AppModels.*;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import com.flowmind.system.Accounts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/apps")
public class Applications {
    private final JdbcTemplate db;
    private final Accounts accounts;

    public Applications(JdbcTemplate db, Accounts accounts) {
        this.db = db;
        this.accounts = accounts;
    }

    record Details(@Schema(description = "应用名称", example = "知识问答") @NotBlank @Size(max=100) String name, 
                   @Schema(description = "应用描述", example = "回答常见问题") @Size(max=4000) String description) {}
    record Draft(@Schema(description = "读取时获得的草稿版本", example = "0") @NotNull @PositiveOrZero Long canvasVersion, 
                 @Schema(description = "画布内容", implementation = Canvas.class) @NotNull JsonNode canvas) {}

    @GetMapping
    @Operation(tags = "应用管理", operationId = "listApps", summary = "列出我的应用",
            description = "按更新时间倒序返回当前账号未删除的应用。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AppsResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result list() {
        return Result.ok(db.queryForList("select id::text as id,name,description from app where owner_id=? and not deleted order by updated_at desc", accounts.current()));
    }

    @PostMapping
    @Transactional
    @Operation(tags = "应用管理", operationId = "createApp", summary = "创建应用",
            description = "同时创建版本为 0 的空画布。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CreatedResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result create(@Valid @RequestBody Details input) {
        long id = IdWorker.getId();
        db.update("insert into app(id,owner_id,name,description) values(?,?,?,?)", id, accounts.current(), input.name().strip(), input.description());
        db.update("""
                insert into app_canvas(id,app_id,canvas_json) values(?,?,
                '{"schemaVersion":"1.0","nodes":[],"edges":[],"viewport":{"x":0,"y":0,"zoom":1}}')
                """, IdWorker.getId(), id);
        return Result.ok(Map.of("appId", Long.toString(id), "canvasVersion", 0));
    }

    private void check(int count) {
        if (count == 0) throw new Failure(40301,"应用不存在或无权访问");
    }

    @GetMapping("/{id}")
    @Operation(tags = "应用管理", operationId = "getApp", summary = "获取应用详情",
            description = "仅所有者可访问。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AppResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 应用不存在或无权访问",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result detail(@Parameter(description = "应用 ID", example = "1987654321000000002") @PathVariable long id) {
        var rows = db.queryForList("select id::text as id,name,description from app where id=? and owner_id=? and not deleted",id,accounts.current());
        check(rows.size());
        return Result.ok(rows.getFirst());
    }

    @PutMapping("/{id}")
    @Operation(tags = "应用管理", operationId = "updateApp", summary = "编辑应用",
            description = "更新自己的应用名称和描述。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = EmptyResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 应用不存在或无权访问",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result edit(@Parameter(description = "应用 ID", example = "1987654321000000002") @PathVariable long id,@Valid @RequestBody Details input) {
        check(db.update("update app set name=?, description=?, updated_at=now() where id=? and owner_id=? and not deleted",
                input.name().strip(),input.description(),id,accounts.current()));
        return Result.ok(null);
    }

    @DeleteMapping("/{id}")
    @Operation(tags = "应用管理", operationId = "deleteApp", summary = "删除应用",
            description = "逻辑删除自己的应用，删除后无法访问草稿。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = EmptyResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 应用不存在或无权访问",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result delete(@Parameter(description = "应用 ID", example = "1987654321000000002") @PathVariable long id) {
        check(db.update("update app set deleted=true,updated_at=now() where id=? and owner_id=? and not deleted",id,accounts.current()));
        return Result.ok(null);
    }

    @GetMapping("/{id}/canvas")
    @Operation(tags = "画布草稿管理", operationId = "getCanvas", summary = "读取画布草稿",
            description = "仅所有者可读取，返回草稿引用的聊天模型状态及停用时间。保存时需提交返回的 canvasVersion。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = DraftResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 应用不存在或无权访问",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result read(@Parameter(description = "应用 ID", example = "1987654321000000002") @PathVariable long id) {
        var rows = db.queryForList("""
                select jsonb_build_object('canvasVersion',canvas_version,'canvas',canvas_json,
                    'bindings',coalesce((select jsonb_agg(jsonb_build_object(
                        'id',m.id::text,'name',m.name,'disableAt',m.disable_at,
                        'status',case when not m.enabled or m.disable_at<=now() then 'DISABLED'
                                      when m.disable_at is not null then 'DEPRECATING' else 'ACTIVE' end))
                        from model_config m where m.model_type='CHAT' and m.id::text in (
                            select n #>> '{config,modelId}' from jsonb_array_elements(canvas_json->'nodes') n
                            where n->>'type'='llm')), '[]'::jsonb))::text
                from app_canvas join app on app.id=app_id where app.id=? and owner_id=? and not deleted
                """, String.class,id,accounts.current());
        check(rows.size());
        return Result.ok(new com.fasterxml.jackson.databind.util.RawValue(rows.getFirst()));
    }

    @PutMapping("/{id}/canvas")
    @Transactional
    @Operation(tags = "画布草稿管理", operationId = "saveCanvas", summary = "保存画布草稿",
            description = "仅所有者。允许未完成的画布。HTTP 节点限 GET/POST，填写地址时使用无查询串的 HTTPS URL，禁止凭据字段。新增知识检索引用必须属于本人且未锁定、未迁移中。新增或替换的聊天模型必须为 ACTIVE，允许保留原失效引用。成功后版本加一，冲突时保留本地修改并重新读取。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SavedResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 应用不存在或无权访问",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "409", description = "40901 草稿版本冲突",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result save(@Parameter(description = "应用 ID", example = "1987654321000000002") @PathVariable long id,@Valid @RequestBody Draft draft) {
        long owner = accounts.current();
        JsonNode c = draft.canvas();
        if (!c.path("nodes").isArray() || !c.path("edges").isArray() || !c.path("viewport").isObject()
                || !"1.0".equals(c.path("schemaVersion").asText()))
            throw new Failure(40001,"请检查画布版本、节点、连线和视口");
        for(var node:c.path("nodes")) if("httpRequest".equals(node.path("type").asText()))
            com.flowmind.engine.GraphCompiler.validateHttpDraft(node.path("config"),node.path("id").asText());
        check(db.update("update app set updated_at=now() where id=? and owner_id=? and not deleted",id,owner));
        // Keep unchanged references editable after retirement. A copied node is a new binding.
        var libraries=db.queryForList("""
                select distinct n #>> '{config,kbId}' as kb
                from app_canvas c cross join lateral jsonb_array_elements(?::jsonb) n
                where c.app_id=? and c.canvas_version=? and n->>'type'='knowledgeRetrieval'
                and n #>> '{config,kbId}' is not null and not exists (
                    select from jsonb_array_elements(c.canvas_json->'nodes') old
                    where old->>'type'='knowledgeRetrieval' and old->>'id'=n->>'id'
                    and old #> '{config,kbId}'=n #> '{config,kbId}')
                order by kb
                """,String.class,c.get("nodes").toString(),id,draft.canvasVersion());
        for(String kb:libraries) {
            if(db.queryForList("""
                    select b.id from knowledge_base b join model_config m on m.id=b.embedding_model_id
                    where b.id::text=? and b.owner_id=? and not b.deleted and b.migration_target_id is null
                    and m.enabled and (m.disable_at is null or m.disable_at>clock_timestamp()) for share
                    """,Long.class,kb,owner).isEmpty()) throw new Failure(40001,"请选择本人可用的知识库");
        }
        var changes=db.queryForList("""
                select distinct n #>> '{config,modelId}' as model
                from app_canvas c cross join lateral jsonb_array_elements(?::jsonb) n
                where c.app_id=? and c.canvas_version=? and n->>'type'='llm'
                  and n #>> '{config,modelId}' is not null and n #>> '{config,modelId}' <> ''
                  and not exists (
                    select from jsonb_array_elements(c.canvas_json->'nodes') old
                    where old->>'type'='llm' and old->>'id'=n->>'id'
                    and old #> '{config,modelId}'=n #> '{config,modelId}')
                order by model
                """,String.class,c.get("nodes").toString(),id,draft.canvasVersion());
        for (String model:changes) {
            if (db.queryForList("""
                    select id from model_config where id::text=? and model_type='CHAT'
                    and enabled and disable_at is null for share
                    """,Long.class,model).isEmpty())
                throw new Failure(40001,"新增或更换节点时请选择可用聊天模型");
        }
        if (db.update("""
                update app_canvas set canvas_json=?::jsonb,canvas_version=canvas_version+1,updated_at=now()
                where app_id=? and canvas_version=?
                """,c.toString(),id,draft.canvasVersion())==0)
            throw new Failure(40901,"版本冲突，本地修改已保留，请复制后重新加载");
        return Result.ok(Map.of("canvasVersion",draft.canvasVersion()+1));
    }
}
