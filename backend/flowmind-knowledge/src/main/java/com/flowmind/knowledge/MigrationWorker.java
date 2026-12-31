package com.flowmind.knowledge;

import com.flowmind.ai.ModelRegistry;
import com.flowmind.common.Result.Failure;
import java.util.Arrays;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("!test")
public class MigrationWorker implements org.springframework.beans.factory.InitializingBean {
    private final Knowledge knowledge;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    public MigrationWorker(Knowledge knowledge,TransactionTemplate tx) {
        this.knowledge=knowledge;
        this.db=knowledge.db();
        this.tx=tx;
    }

    record Job(long kb,long target,int attempt) {}
    record Part(long id,String content) {}

    private List<Job> pending() {
        return db.query("""
                select id,migration_target_id,migration_attempt from knowledge_base
                where migration_target_id is not null and not deleted order by updated_at
                """,(r,i)->new Job(r.getLong(1),r.getLong(2),r.getInt(3)));
    }

    @Override public void afterPropertiesSet() { recover(); }
    public void recover() {
        for(var job:pending()) finish(job,"迁移被中断，请重试");
    }

    @Scheduled(fixedDelay=1200,scheduler="migrationScheduler")
    public void poll() {
        for(var job:pending()) {
            try {
                migrate(job);
            } catch(RuntimeException ex) {
                finish(job,"迁移失败，请检查目标模型后重试");
            }
        }
    }

    private boolean current(Job job) {
        return !db.queryForList("""
                select id from knowledge_base where id=? and migration_target_id=? and migration_attempt=?
                and not deleted for update
                """,job.kb,job.target,job.attempt).isEmpty();
    }

    private void active(Job job) {
        if(db.queryForList("""
                select id from model_config where id=? and enabled and disable_at is null
                and model_type='EMBEDDING' for share
                """,job.target).isEmpty()) throw new Failure(40903,"目标模型已不可用");
    }

    private void migrate(Job job) {
        while(true) {
            var batch=db.query("""
                    select c.id,c.content from knowledge_chunk c join knowledge_document d on d.id=c.document_id
                    join knowledge_base b on b.id=c.kb_id
                    where b.id=? and b.migration_target_id=? and b.migration_attempt=? and not b.deleted
                    and d.status='READY' and not d.deleted and c.pending_embedding is null order by c.id limit 32
                    """,(r,i)->new Part(r.getLong(1),r.getString(2)),job.kb,job.target,job.attempt);
            if(batch.isEmpty()) {
                finish(job,null);
                return;
            }
            active(job);
            var endpoint=knowledge.models().resolve(ModelRegistry.Kind.EMBEDDING,job.target);
            var values=batch.stream().map(part->new Object[]{
                Arrays.toString(knowledge.gateway().embed(endpoint,part.content)),part.id,job.kb
            }).toList();
            if(!Boolean.TRUE.equals(tx.execute(status->{
                if(!current(job)) return false;
                active(job);
                db.batchUpdate("update knowledge_chunk set pending_embedding=?::vector where id=? and kb_id=?",values);
                return true;
            }))) return;
        }
    }

    private void finish(Job job,String error) {
        tx.executeWithoutResult(status->{
            if(!current(job)) return;
            if(error==null) {
                active(job);
                if(Boolean.TRUE.equals(db.queryForObject("""
                        select exists(select from knowledge_chunk c join knowledge_document d on c.document_id=d.id
                        where c.kb_id=? and not d.deleted and d.status='READY' and c.pending_embedding is null)
                        """,Boolean.class,job.kb))) throw new IllegalStateException("切片未完成");
                db.update("""
                        update knowledge_chunk set embedding=pending_embedding,pending_embedding=null
                        where kb_id=? and pending_embedding is not null
                        """,job.kb);
            } else {
                db.update("update knowledge_chunk set pending_embedding=null where kb_id=? and pending_embedding is not null",job.kb);
            }
            db.update("""
                    update knowledge_base set embedding_model_id=case when ? then migration_target_id else embedding_model_id end,
                    migration_target_id=null,migration_error=?,updated_at=now() where id=?
                    """,error==null,error,job.kb);
            db.update("""
                    update migration_preview set finished_at=clock_timestamp(),succeeded=?
                    where kb_id=? and attempt=? and started_at is not null
                    """,error==null,job.kb,job.attempt);
            db.update("""
                    insert into user_notice(recipient_id,event_key,body)
                    select owner_id,?,'知识库「'||name||'」'||? from knowledge_base where id=?
                    on conflict do nothing
                    ""","migration/"+job.kb+"/"+job.attempt+"/"+job.target,error==null?"迁移成功":error,job.kb);
        });
    }
}
