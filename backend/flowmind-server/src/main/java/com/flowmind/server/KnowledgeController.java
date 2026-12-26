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
                    @Schema(description="迁移失败原因") String migrationError) {}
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
                        where c.kb_id=b.id and d.status='READY' and not d.deleted) end,b.migration_error
                from knowledge_base b join model_config m on m.id=b.embedding_model_id
                where b.owner_id=? and not b.deleted order by b.updated_at desc,b.id desc
                """,(r,i)->new BaseView(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),
                        r.getObject(7,java.time.OffsetDateTime.class),r.getString(8),r.getInt(9),r.getString(10)),accounts.current()));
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

    record MigrationInput(@Schema(description="正常启用的目标向量模型 ID",example="123") @NotBlank @Pattern(regexp="[1-9][0-9]{0,18}") String targetId,
                          @Schema(description="确认文本外发、费用与召回变化") @NotNull @AssertTrue Boolean confirmed) {}

    @Transactional
    @PostMapping("/{kbId}/migrations")
    @Operation(operationId="migrateKnowledge",summary="启动手动迁移",description="仅所有者确认风险后可操作。无在途任务时切换到其他 ACTIVE 模型，迁移期间暂停检索与文档变更。")
    @ApiResponse(responseCode="200",description="已加入队列，轮询知识库列表",content=@Content(schema=@Schema(implementation=EmptyResult.class)))
    public Result migrate(@Parameter(description="知识库 ID") @PathVariable long kbId,@Valid @RequestBody MigrationInput input) {
        long current=knowledge.usable(accounts.current(),kbId,true,true);
        if(!Boolean.TRUE.equals(input.confirmed)) throw new Failure(40001,"请确认迁移风险");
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

    record Notice(@Schema(description="事件唯一键") String key,@Schema(description="通知正文") String body,
                  @Schema(description="通知时间") java.time.OffsetDateTime createdAt,@Schema(description="是否已读") boolean read) {}
    record NoticesResult(int code,String message,List<Notice> data,String traceId) {}

    @GetMapping("/notices")
    @Operation(operationId="listNotices",summary="我的站内通知",description="仅返回本人模型变更和知识库迁移通知，最新优先。")
    @ApiResponse(responseCode="200",description="通知列表",content=@Content(schema=@Schema(implementation=NoticesResult.class)))
    public Result notices() {
        return Result.ok(db.query("""
                select event_key,body,created_at,read_at is not null from user_notice
                where recipient_id=? order by created_at desc,event_key
                """,(r,i)->new Notice(r.getString(1),r.getString(2),r.getObject(3,java.time.OffsetDateTime.class),r.getBoolean(4)),accounts.current()));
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
