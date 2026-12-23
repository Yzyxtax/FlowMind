package com.flowmind.knowledge;

import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;


@Service
public record Knowledge(JdbcTemplate db,ModelRegistry models,ModelGateway gateway) {
    public record Source(String docId,String filename) {}
    public record Hit(String content,double score,
                      Source metadata) {}

    public long binding(long owner,long kb) {
        var ids=db.queryForList("select embedding_model_id from knowledge_base where owner_id=? and id=? and not deleted",
                Long.class,owner,kb);
        if(ids.isEmpty()) throw new Failure(40404,"知识库不存在");
        return ids.getFirst();
    }

    public long usable(long owner,long kb,boolean lock,boolean allowLocked) {
        var rows=db.queryForList("""
                select b.embedding_model_id,b.migration_target_id,
                (not m.enabled or coalesce(m.disable_at<=clock_timestamp(),false)) as locked
                from knowledge_base b join model_config m on m.id=b.embedding_model_id
                where b.owner_id=? and b.id=? and not b.deleted
                """+(lock?" for update of b for share of m":""),owner,kb);
        if(rows.isEmpty()) throw new Failure(40404,"知识库不存在");
        var row=rows.getFirst();
        if(row.get("migration_target_id")!=null) throw new Failure(40905,"知识库迁移中，请稍后重试");
        if(!allowLocked && Boolean.TRUE.equals(row.get("locked"))) throw new Failure(40904,"知识库已锁定，请迁移向量模型");
        return (long)row.get("embedding_model_id");
    }

    public List<Hit> search(long owner,long kb,String query,int topK) {
        if(query==null || query.isBlank() || topK<1) throw new Failure(40001,"请填写问题和正整数召回数量");
        long model=usable(owner,kb,false,false);
        var endpoint=models.resolve(ModelRegistry.Kind.EMBEDDING,model);
        var vector=Arrays.toString(gateway.embed(endpoint,query));
        var hits=rank(owner,kb,model,vector,topK);
        if(usable(owner,kb,false,false)!=model) throw new Failure(40903,"知识库绑定已变化，请重试");
        endpoint.check().run();
        return hits;
    }

    private List<Hit> rank(long owner,long kb,long model,String vector,int topK) {
        return db.query("""
                select c.content,d.id,d.original_filename,c.embedding <=> ?::vector as distance
                from knowledge_chunk c join knowledge_document d on d.id=c.document_id
                join knowledge_base b on b.id=c.kb_id
                where b.id=? and b.owner_id=? and b.migration_target_id is null and b.embedding_model_id=? and not b.deleted
                and not d.deleted and d.status='READY'
                order by distance,c.document_id,c.chunk_index limit ?
                """,(r,i)->new Hit(r.getString(1),1-r.getDouble(4),new Source(r.getString(2),r.getString(3))),
                vector,kb,owner,model,topK);
    }
}
