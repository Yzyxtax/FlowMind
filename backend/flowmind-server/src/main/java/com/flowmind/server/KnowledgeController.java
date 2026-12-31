package com.flowmind.server;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import com.flowmind.knowledge.*;
import com.flowmind.system.Accounts;
import com.flowmind.system.ApiModels.EmptyResult;
import com.flowmind.system.ApiModels.ErrorResult;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/knowledge")
@Tag(name="知识库管理")
@SecurityRequirement(name="loginToken")
@ApiResponse(responseCode="401",description="40101 请重新登录")
@ApiResponse(responseCode="400",description="40001 请核对名称、文件类型或查询参数")
@ApiResponse(responseCode="409",description="40903 资源状态冲突，40904 已锁定请迁移，40905 迁移中请等待")
@ApiResponse(responseCode="404",description="40404 资源不存在或无权访问，40402 模型不可用")
public class KnowledgeController {
    private final Accounts accounts;
    private final Knowledge knowledge;
    private final JdbcTemplate db;
    private final Path root;

    public KnowledgeController(Accounts accounts,Knowledge knowledge,JdbcTemplate db,@Value("${flowmind.storage}") Path root) {
        this.accounts=accounts;
        this.knowledge=knowledge;
        this.db=db;
        this.root=root;
    }

    record BaseInput(@Schema(description="知识库名称",example="员工手册") @NotBlank @Size(max=100) String name,
                     @Schema(description="知识库说明") @Size(max=4000) String description,
                     @Schema(description="仅创建时指定 ACTIVE 向量模型 ID，省略使用默认项",example="123") @Pattern(regexp="[1-9][0-9]{0,18}") String embeddingModelId) {}
    record SearchInput(@Schema(description="检索问题",example="如何请假") @NotBlank String query,
                       @Schema(description="召回条数",defaultValue="5") @Positive Integer topK) {}
    record BaseView(@Schema(description="知识库 ID") String kbId,@Schema(description="名称") String name,
                    @Schema(description="说明") String description,@Schema(description="向量模型 ID") String embeddingModelId,
                    @Schema(description="绑定模型名") String modelName,
                    @Schema(description="知识库状态",allowableValues={"ACTIVE","DEPRECATING","LOCKED","MIGRATING"}) String status,
                    @Schema(description="计划截止时间") java.time.OffsetDateTime disableAt,
                    @Schema(description="迁移目标 ID") String targetId,
                    @Schema(description="已暂存就绪切片百分比") int progress,
                    @Schema(description="迁移失败原因") String migrationError,
                    @Schema(description="最近一次迁移的估算和实际耗时") String migrationResult,
                    @Schema(description="未删除的文档总数，含处理中与失败文档",minimum="0") long documentCount) {}
    record DocView(@Schema(description="文档 ID") String docId,@Schema(description="原文件名") String filename,
                   @Schema(description="处理状态",allowableValues={"UPLOADED","PARSING","CHUNKING","EMBEDDING","READY","FAILED"}) String status,
                   @Schema(description="失败原因") String error,@Schema(description="处理批次") int attempt) {}
    record BaseId(@Schema(description="知识库 ID") String kbId) {}
    record DocId(@Schema(description="文档 ID") String docId) {}
    record BasesResult(int code,String message,List<BaseView> data,String traceId) {}
    record DocsResult(int code,String message,List<DocView> data,String traceId) {}
    record HitsResult(int code,String message,List<Knowledge.Hit> data,String traceId) {}
    record CreatedBaseResult(int code,String message,BaseId data,String traceId) {}
    record UploadedDocResult(int code,String message,DocId data,String traceId) {}

    @GetMapping
    @Operation(operationId="listKnowledge",summary="查询我的知识库",description="登录后仅可操作本人资源。查询我的知识库。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=BasesResult.class)))
    public Result list() {
        return Result.ok(db.query("""
                select b.id,b.name,b.description,b.embedding_model_id,m.name,
                    case when b.migration_target_id is not null then 'MIGRATING'
                         when not m.enabled or m.disable_at<=statement_timestamp() then 'LOCKED'
                         when m.disable_at is not null then 'DEPRECATING' else 'ACTIVE' end,
                    m.disable_at,b.migration_target_id,
                    case when b.migration_target_id is not null then (
                        select 100*count(c.pending_embedding)/nullif(count(*),0)
                        from knowledge_chunk c join knowledge_document d on d.id=c.document_id
                        where c.kb_id=b.id and d.status='READY' and not d.deleted) end,b.migration_error,
                    (select concat(case when succeeded then '成功' else '失败' end,' · 预计费用 ',fee,
                        ' · 预计耗时 ',coalesce(seconds::text||' 秒','未知'),' · 实际耗时 ',
                        round(extract(epoch from finished_at-started_at),2),' 秒 · 实际用量与费用未返回')
                     from migration_preview where kb_id=b.id and attempt=b.migration_attempt and finished_at is not null),
                    (select count(*) from knowledge_document doc where doc.kb_id=b.id and not doc.deleted)
                from knowledge_base b join model_config m on m.id=b.embedding_model_id
                where b.owner_id=? and not b.deleted order by b.updated_at desc,b.id desc
                """,(r,i)->new BaseView(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),
                        r.getObject(7,java.time.OffsetDateTime.class),r.getString(8),r.getInt(9),r.getString(10),r.getString(11),r.getLong(12)),accounts.current()));
    }

    @PostMapping
    @Operation(operationId="createKnowledge",summary="指定正常启用的向量模型或使用默认项创建知识库",description="登录后仅可操作本人资源。指定正常启用的向量模型或使用默认项创建知识库。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=CreatedBaseResult.class)))
    public Result create(@Valid @RequestBody BaseInput input) {
        long id=IdWorker.getId();
        if(db.update("""
                insert into knowledge_base(id,owner_id,name,description,embedding_model_id)
                select ?,?,?,?,id from model_config where model_type='EMBEDDING' and enabled and disable_at is null
                and (case when ?::text is null then is_default else id::text=? end) for share
                """,id,accounts.current(),input.name.strip(),input.description,input.embeddingModelId,input.embeddingModelId)==0)
            throw new Failure(40402,"请选择正常启用的向量模型或配置默认项");
        return Result.ok(new BaseId(""+id));
    }

    private void changed(int rows) {
        if(rows!=1) throw new Failure(40404,"资源不存在");
    }

    record PreviewInput(@Schema(description="正常启用的目标向量模型 ID",example="123") @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String targetId) {}
    record Preview(@Schema(description="十分钟内有效的一次性预览 ID") String previewId,
                   @Schema(description="接收服务主机") String provider,
                   @Schema(description="发送文档数") long documents,
                   @Schema(description="发送切片数") long chunks,
                   @Schema(description="逐片估算 Token") long tokens,
                   @Schema(description="单价，未配置为空") String price,
                   @Schema(description="每计价单位 Token 数") Integer unit,
                   @Schema(description="计价币种") String currency,
                   @Schema(description="预估费用，非账单") String fee,
                   @Schema(description="同配置历史中位吞吐，片/秒") Double rate,
                   @Schema(description="预计秒数，无历史为空") Long seconds) {}
    record PreviewResult(int code,String message,Preview data,String traceId) {}

    @Transactional
    @PostMapping(value="/{kbId}/migrations/preview",produces="application/json")
    @Operation(operationId="previewKnowledgeMigration",summary="预估知识库迁移费用与耗时",
            description="仅库所有者可预览其他正常向量模型。只在本地统计就绪切片，不调用供应商。")
    @ApiResponse(responseCode="200",description="预估及确认凭证",content=@Content(schema=@Schema(implementation=PreviewResult.class)))
    public Result preview(@Parameter(description="知识库 ID") @PathVariable long kbId,@Valid @RequestBody PreviewInput input) {
        long owner=accounts.current();
        long source=knowledge.usable(owner,kbId,true,true);
        lockTarget(kbId,input.targetId,source);
        db.update("delete from migration_preview where started_at is null and expires_at<=now()");
        var rows=db.query("""
                select s.*,m.base_url,m.unit_price,m.currency,m.token_unit,
                    (select percentile_cont(0.5) within group(order by rate) from (
                        select p.chunks::float8/extract(epoch from finished_at-started_at) rate
                        from migration_preview p where p.config_hash=s.config_hash and succeeded
                        and finished_at>started_at order by finished_at desc limit 20
                    ) history) rate
                from model_config m cross join lateral migration_scope(?,m.id) s where m.id::text=?
                """,(r,i)->{
            var price=r.getBigDecimal("unit_price");
            var unit=r.getObject("token_unit",Integer.class);
            long tokens=r.getLong("tokens"), chunks=r.getLong("chunks");
            var rate=r.getObject("rate",Double.class);
            String fee=price==null?"费用未知":r.getString("currency")+" "+price.multiply(java.math.BigDecimal.valueOf(tokens))
                    .divide(java.math.BigDecimal.valueOf(unit),java.math.MathContext.DECIMAL64).stripTrailingZeros().toPlainString();
            String host=java.net.URI.create(r.getString("base_url")).getHost();
            var view=new Preview(UUID.randomUUID().toString(),host==null?"未识别服务主机":host,
                    r.getLong("documents"),chunks,tokens,price==null?null:price.toPlainString(),unit,
                    r.getString("currency"),fee,rate,rate==null?null:(long)Math.ceil(chunks/rate));
            return new Snapshot(view,r.getBytes("fingerprint"),r.getBytes("config_hash"));
        },kbId,input.targetId);
        if(rows.isEmpty())throw new Failure(40903,"没有可迁移的就绪切片");
        var snapshot=rows.getFirst();
        var v=snapshot.view;
        db.update("""
                insert into migration_preview(id,kb_id,owner_id,attempt,fingerprint,config_hash,chunks,fee,seconds)
                select ?::uuid,id,owner_id,migration_attempt+1,?,?,?,?,? from knowledge_base where id=?
                """,v.previewId,snapshot.fingerprint,snapshot.config,v.chunks,v.fee,v.seconds,kbId);
        return Result.ok(v);
    }
    private record Snapshot(Preview view,byte[] fingerprint,byte[] config) {}

    private void lockTarget(long kb,String target,long source) {
        if(db.queryForList("""
                select id from model_config where id::text=? and enabled and disable_at is null
                and model_type='EMBEDDING' and id<>? and not exists(
                    select from knowledge_document where kb_id=? and not deleted and status not in ('READY','FAILED'))
                for share
                """,target,source,kb).isEmpty()) throw new Failure(40903,"请等待文档处理完成并选择其他正常启用的向量模型");
    }
    record MigrationInput(@Schema(description="正常启用的目标向量模型 ID",example="123") @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String targetId,
                          @Schema(description="确认文本外发、费用与召回变化") @NotNull @AssertTrue Boolean confirmed,
                          @Schema(description="预览凭证，缺失或失效时重新预览") String previewId) {}

    @Transactional
    @PostMapping("/{kbId}/migrations")
    @Operation(operationId="migrateKnowledge",summary="启动手动迁移",description="仅所有者确认风险后可操作。凭证失效或范围、价格变化返回 40903，请重新预览。无在途任务时切换到其他 ACTIVE 模型，迁移期间暂停检索与文档变更。")
    @ApiResponse(responseCode="200",description="已加入队列，轮询知识库列表",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    public Result migrate(@Parameter(description="知识库 ID") @PathVariable long kbId,@Valid @RequestBody MigrationInput input) {
        long current=knowledge.usable(accounts.current(),kbId,true,true);
        if(!Boolean.TRUE.equals(input.confirmed)) throw new Failure(40001,"请确认迁移风险");
        lockTarget(kbId,input.targetId,current);
        if(db.update("""
                update migration_preview p set started_at=clock_timestamp()
                from migration_scope(?,?::bigint) s
                where p.id::text=? and p.kb_id=? and p.owner_id=? and p.fingerprint=s.fingerprint
                and p.started_at is null and p.expires_at>clock_timestamp()
                """,kbId,input.targetId,input.previewId,kbId,accounts.current())!=1)
            throw new Failure(40903,"预览失效或目标、价格、切片已变化，请重新预览");
        if(db.update("""
                with target as (
                    select id from model_config where id::text=? and enabled and disable_at is null
                    and model_type='EMBEDDING' and id<>? for share)
                update knowledge_base b set migration_target_id=target.id,
                    migration_attempt=migration_attempt+1,migration_error=null,updated_at=now()
                from target where b.id=? and not exists(select from knowledge_document where kb_id=? and not deleted
                    and status not in ('READY','FAILED'))
                """,input.targetId,current,kbId,kbId)!=1)
            throw new Failure(40903,"请等待文档处理完成并选择其他正常启用的向量模型");
        return Result.ok(null);
    }

    record Target(@Schema(description="关联类型",allowableValues={"app","kb"}) String kind,
                  @Schema(description="本人可访问的资源 ID") String id,
                  @Schema(description="当前名称") String name,
                  @Schema(description="处理状态或不可访问原因") String state) {}
    record Notice(@Schema(description="事件唯一键") String key,@Schema(description="通知正文") String body,
                  @Schema(description="通知时间") java.time.OffsetDateTime createdAt,@Schema(description="是否已读") boolean read,
                  @Schema(description="模型截止时间，历史记录可能为空") java.time.OffsetDateTime deadline,
                  @Schema(description="已复核当前所有权的关联对象") List<Target> targets) {}
    record NoticesResult(int code,String message,List<Notice> data,String traceId) {}

    @GetMapping("/notices")
    @Operation(operationId="listNotices",summary="我的站内通知",description="仅返回本人模型变更和知识库迁移通知，最新优先。已读与依赖处理状态独立，失去权限时隐藏关联入口。")
    @ApiResponse(responseCode="200",description="通知列表",content=@Content(schema=@Schema(implementation=NoticesResult.class)))
    public Result notices() {
        Map<String,Notice> rows=new LinkedHashMap<>();
        db.query("""
                with notices as (
                    select n.*,split_part(event_key,'/',1) as model,
                        split_part(event_key,'/',2) as pv,
                        unnest(coalesce(targets,array[case when event_key like 'migration/%'
                            then 'kb/'||split_part(event_key,'/',2)
                            else split_part(event_key,'/',4)||'/'||split_part(event_key,'/',5) end])) as target
                    from user_notice n where recipient_id=?
                ), resources as (
                    select 'app/'||id as target,id,owner_id,name,deleted from app
                    union all select 'kb/'||id,id,owner_id,name,deleted from knowledge_base
                ), refs as (
                    select model_id,owner_id,resource_id,source='KB' as kb,bool_or(source='LIVE') as live,
                        bool_or(source='DRAFT') as draft from model_reference
                    where source<>'HISTORY' and owner_id=? group by model_id,owner_id,resource_id,source='KB'
                )
                select n.event_key,n.body,n.created_at,n.read_at is not null,
                    coalesce(n.deadline,m.disable_at),split_part(n.target,'/',1),r.id::text,r.name,
                    case when r.id is null or r.deleted then '资源已删除'
                         when r.owner_id<>n.recipient_id then '无访问权限'
                         when n.model='migration' then '查看迁移结果'
                         when m.id is null or (m.enabled and m.disable_at is null) or f.resource_id is null then '已处理'
                         when f.kb then '请迁移知识库'
                         when f.live and not f.draft then '线上仍受影响，请重新发布'
                         when f.live then '请修复草稿并重新发布'
                         else '请修复草稿' end
                from notices n left join resources r on r.target=n.target
                left join model_config m on m.id::text=n.model and m.plan_version::text=n.pv
                left join refs f on f.model_id=m.id and f.resource_id=r.id and f.owner_id=n.recipient_id
                    and f.kb=(n.target like 'kb/%')
                order by n.created_at desc,n.event_key,n.target
                """,r->{
            String key=r.getString(1);
            var notice=rows.get(key);
            if (notice==null) {
                notice=new Notice(key,r.getString(2),r.getObject(3,java.time.OffsetDateTime.class),
                        r.getBoolean(4),r.getObject(5,java.time.OffsetDateTime.class),new ArrayList<>());
                rows.put(key,notice);
            }
            String state=r.getString(9);
            boolean allowed=!Set.of("资源已删除","无访问权限","已处理").contains(state);
            notice.targets.add(new Target(r.getString(6),allowed?r.getString(7):null,allowed?r.getString(8):null,state));
        },accounts.current(),accounts.current());
        return Result.ok(List.copyOf(rows.values()));
    }

    @PostMapping("/notices/read-all")
    @Operation(operationId="readAllNotices",summary="全部标为已读",
            description="登录后仅更新本人所有未读通知，包括筛选范围外的通知。重复操作保留首次已读时间。")
    @ApiResponse(responseCode="200",description="成功，data 为空",content=@Content(mediaType="application/json",schema=@Schema(implementation=EmptyResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请刷新后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result readAll() {
        db.update("update user_notice set read_at=statement_timestamp() where recipient_id=? and read_at is null",accounts.current());
        return Result.ok(null);
    }

    @PostMapping("/notices/read")
    @Operation(operationId="readNotice",summary="标记通知已读",description="仅标记本人指定的站内通知，重复操作保持首次已读时间。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    public Result read(@Parameter(description="事件唯一键") @RequestParam String key) {
        changed(db.update("update user_notice set read_at=coalesce(read_at,now()) where recipient_id=? and event_key=?",accounts.current(),key));
        return Result.ok(null);
    }

    @PutMapping("/{kbId}")
    @Operation(operationId="editKnowledge",summary="修改知识库名称和说明",description="登录后仅可操作本人资源。修改知识库名称和说明。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    public Result edit(@Parameter(description="知识库 ID") @PathVariable long kbId,@Valid @RequestBody BaseInput input) {
        changed(db.update("update knowledge_base set name=?,description=?,updated_at=now() where id=? and owner_id=? and not deleted",
                input.name.strip(),input.description,kbId,accounts.current()));
        return Result.ok(null);
    }

    @Transactional
    @DeleteMapping("/{kbId}")
    @Operation(operationId="deleteKnowledge",summary="删除知识库并异步清理文档",description="登录后仅可操作本人资源。删除知识库并异步清理文档。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    public Result delete(@Parameter(description="知识库 ID") @PathVariable long kbId) {
        knowledge.usable(accounts.current(),kbId,true,true);
        changed(db.update("update knowledge_base set deleted=true where id=? and owner_id=? and not deleted",kbId,accounts.current()));
        db.update("update knowledge_document set deleted=true where kb_id=?",kbId);
        return Result.ok(null);
    }

    @GetMapping("/{kbId}/documents")
    @Operation(operationId="listDocuments",summary="轮询文档处理状态和失败原因",description="登录后仅可操作本人资源。轮询文档处理状态和失败原因。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=DocsResult.class)))
    public Result documents(@Parameter(description="知识库 ID") @PathVariable long kbId) {
        knowledge.binding(accounts.current(),kbId);
        return Result.ok(db.query("""
                select id,original_filename,status,error_message,attempt from knowledge_document
                where kb_id=? and not deleted order by created_at desc
                """,(r,i)->new DocView(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getInt(5)),kbId));
    }

    @PostMapping(value="/{kbId}/documents",consumes="multipart/form-data")
    @ApiResponse(responseCode="413",description="41301 上传超限，请将单个文件拆分至 50 MB 以内",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @Operation(operationId="uploadDocument",summary="上传非空 PDF、DOCX、TXT 或 MD，最大 50 MB，后台解析",description="登录后仅可操作本人资源。上传非空 PDF、DOCX、TXT 或 MD，最大 50 MB，后台解析。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=UploadedDocResult.class)))
    @Transactional
    public Result upload(@Parameter(description="知识库 ID") @PathVariable long kbId,@Parameter(description="文档文件") @RequestPart("file") MultipartFile file) throws Exception {
        long owner=accounts.current();
        knowledge.binding(owner,kbId);
        if(file.getSize()>Documents.LIMIT) throw new Failure(41301,"文件超过 50 MB");
        String name=Objects.toString(file.getOriginalFilename(),"").replace('\\','/');
        name=name.substring(name.lastIndexOf('/')+1);
        int dot=name.lastIndexOf('.');
        String type=name.substring(dot+1).toLowerCase(Locale.ROOT);
        if(file.isEmpty() || dot<1 || !Set.of("pdf","docx","txt","md").contains(type))
            throw new Failure(40001,"仅支持非空 PDF、DOCX、TXT 和 MD");
        String key=UUID.randomUUID().toString();
        Files.createDirectories(root);
        Path path=root.resolve(key);
        long id=IdWorker.getId();
        try {
            var hash=MessageDigest.getInstance("SHA-256");
            try(var in=new java.security.DigestInputStream(file.getInputStream(),hash)) {
                var header=in.readNBytes(5);
                boolean pdf=Arrays.equals(header,"%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                boolean zip=header.length>=4 && header[0]==80 && header[1]==75 && header[2]==3 && header[3]==4;
                if((type.equals("txt") || type.equals("md")) && new String(header,java.nio.charset.StandardCharsets.ISO_8859_1).indexOf(0)>=0)
                    throw new Failure(40001,"请上传 UTF-8 文本");
                if(pdf!=type.equals("pdf") || zip!=type.equals("docx")) throw new Failure(40001,"文件格式与扩展名不符");
                try(var out=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)) {
                    out.write(header);
                    in.transferTo(out);
                }
            }
            knowledge.usable(owner,kbId,true,false);
            changed(db.update("""
                    insert into knowledge_document(id,kb_id,original_filename,storage_path,file_type,file_size,file_hash)
                    select ?,id,?,?,?,?,? from knowledge_base where id=? and owner_id=? and not deleted for update
                    """,id,name,key,type,file.getSize(),HexFormat.of().formatHex(hash.digest()),kbId,owner));
        } catch(Exception ex) {
            Files.deleteIfExists(path);
            throw ex;
        }
        return Result.ok(new DocId(""+id));
    }

    @DeleteMapping("/{kbId}/documents/{docId}")
    @Operation(operationId="deleteDocument",summary="立即排除文档并异步清理文件与切片",description="登录后仅可操作本人资源。立即排除文档并异步清理文件与切片。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    @Transactional
    public Result remove(@Parameter(description="知识库 ID") @PathVariable long kbId,@Parameter(description="文档 ID") @PathVariable long docId) {
        knowledge.usable(accounts.current(),kbId,true,true);
        changed(db.update("update knowledge_document set deleted=true where kb_id=? and id=? and not deleted",kbId,docId));
        return Result.ok(null);
    }

    @PostMapping("/{kbId}/documents/{docId}/retry")
    @ApiResponse(responseCode="409",description="40903 仅失败文档可重试，40904 已锁定，40905 迁移中")
    @Operation(operationId="retryDocument",summary="将失败文档重新加入处理队列",description="登录后仅可操作本人资源。将失败文档重新加入处理队列。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    @Transactional
    public Result retry(@Parameter(description="知识库 ID") @PathVariable long kbId,@Parameter(description="文档 ID") @PathVariable long docId) {
        knowledge.usable(accounts.current(),kbId,true,false);
        if(db.update("""
                update knowledge_document set status='UPLOADED',error_message=null,updated_at=now()
                where kb_id=? and id=? and status='FAILED' and not deleted
                """,kbId,docId)==0) throw new Failure(40903,"只能重试失败文档");
        return Result.ok(null);
    }

    @PostMapping("/{kbId}/retrieval-test")
    @ApiResponse(responseCode="502",description="50201 向量服务调用失败，请稍后重试")
    @ApiResponse(responseCode="409",description="40903 绑定已变化，40904 已锁定请迁移，40905 迁移中请等待")
    @ApiResponse(responseCode="422",description="42201 请检查向量维度是否为 1024")
    @Operation(operationId="testRetrieval",summary="按余弦相似度检索已就绪文档，默认召回五条",description="登录后仅可操作本人资源。按余弦相似度检索已就绪文档，默认召回五条。")
    @ApiResponse(responseCode="200",description="成功",content=@Content(schema=@Schema(implementation=HitsResult.class)))
    public Result search(@Parameter(description="知识库 ID") @PathVariable long kbId,@Valid @RequestBody SearchInput input) {
        return Result.ok(knowledge.search(accounts.current(),kbId,input.query,input.topK==null?5:input.topK));
    }
}
