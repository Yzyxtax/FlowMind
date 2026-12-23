package com.flowmind.knowledge;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.ai.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("!test")
public class Indexer {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ModelRegistry models;
    private final ModelGateway gateway;
    private final Path root;
    private boolean recovered;

    public Indexer(JdbcTemplate db,TransactionTemplate tx,ModelRegistry models,ModelGateway gateway,
                   @Value("${flowmind.storage}") Path root) {
        this.db=db;
        this.tx=tx;
        this.models=models;
        this.gateway=gateway;
        this.root=root;
    }

    record Job(long id,long kb,String file,String type,int attempt,long model) {}

    public void recover() {
        db.update("""
                update knowledge_document set status='FAILED',error_message='处理被中断，请重试',updated_at=now()
                where status in ('PARSING','CHUNKING','EMBEDDING') and not deleted
                """);
        recovered=true;
    }

    @Scheduled(fixedDelay=1500,scheduler="knowledgeScheduler")
    public void poll() {
        if(!recovered) recover();
        clean();
        var jobs=db.query("""
                update knowledge_document d set status='PARSING',attempt=attempt+1,updated_at=now()
                from knowledge_base b where b.id=d.kb_id and not b.deleted and not d.deleted and d.status='UPLOADED'
                and d.id=(select id from knowledge_document where not deleted and status='UPLOADED' order by created_at limit 1)
                returning d.id,d.kb_id,d.storage_path,d.file_type,d.attempt,b.embedding_model_id
                """,(r,i)->new Job(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getInt(5),r.getLong(6)));
        jobs.forEach(this::process);
    }

    private void clean() {
        var files=db.queryForList("select id,storage_path from knowledge_document where deleted order by updated_at limit 20");
        for(var file:files) {
            try {
                Files.deleteIfExists(root.resolve((String)file.get("storage_path")));
                db.update("delete from knowledge_document where id=? and deleted",file.get("id"));
            } catch(IOException ex) {
                db.update("update knowledge_document set updated_at=now() where id=?",file.get("id"));
            }
        }
    }

    private boolean advance(Job j,String from,String to) {
        return db.update("""
                update knowledge_document set status=?,updated_at=now()
                where id=? and attempt=? and status=? and not deleted
                """,to,j.id,j.attempt,from)==1;
    }

    void process(Job j) {
        String error="无法提取文本，请检查文件格式和内容";
        try {
            var text=Documents.read(root.resolve(j.file),j.type);
            if(!advance(j,"PARSING","CHUNKING")) return;
            var parts=Documents.split(text);
            if(parts.isEmpty() || !advance(j,"CHUNKING","EMBEDDING")) return;
            error="向量化失败，请检查绑定模型后重试";
            var endpoint=models.resolve(ModelRegistry.Kind.EMBEDDING,j.model);
            for(int i=0;i<parts.size();i++) {
                int index=i;
                var part=parts.get(i);
                var vector=Arrays.toString(gateway.embed(endpoint,part));
                if(!Boolean.TRUE.equals(tx.execute(status->{
                    if(db.queryForList("""
                            select id from knowledge_document where id=? and attempt=? and not deleted
                            and status='EMBEDDING' for update
                            """,j.id,j.attempt).isEmpty()) return false;
                    endpoint.check().run();
                    if(index==0) db.update("delete from knowledge_chunk where document_id=?",j.id);
                    db.update("""
                            insert into knowledge_chunk(id,kb_id,document_id,chunk_index,content,embedding)
                            values(?,?,?,?,?,?::vector)
                            """,IdWorker.getId(),j.kb,j.id,index,part,vector);
                    if(index+1==parts.size()) {
                        if(db.queryForObject("select count(*) from knowledge_chunk where document_id=?",Integer.class,j.id)!=parts.size())
                            throw new IllegalStateException();
                        return advance(j,"EMBEDDING","READY");
                    }
                    return true;
                }))) return;
            }
        } catch(Exception ex) {
            db.update("""
                    update knowledge_document set status='FAILED',error_message=?,updated_at=now()
                    where id=? and attempt=? and not deleted and status in ('PARSING','CHUNKING','EMBEDDING')
                    """,error,j.id,j.attempt);
        }
    }
}
