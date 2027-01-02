package com.flowmind.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowmind.common.Result.Failure;
import org.springframework.jdbc.core.JdbcTemplate;

final class CanvasChecks {
    private CanvasChecks() {}

    static void validate(JsonNode c) {
        if (!c.path("nodes").isArray() || !c.path("edges").isArray() || !c.path("viewport").isObject()
                || !"1.0".equals(c.path("schemaVersion").asText()))
            throw new Failure(40001,"请检查画布版本、节点、连线和视口");
        com.flowmind.engine.GraphCompiler.validateClassifierDraft(c);
        for(var node:c.path("nodes")) if("httpRequest".equals(node.path("type").asText()))
            com.flowmind.engine.GraphCompiler.validateHttpDraft(node.path("config"),node.path("id").asText());
    }

    static void bindings(JdbcTemplate db, long owner, JsonNode c, String saved) {
        // Keep unchanged references editable after retirement. A copied node is a new binding.
        var libraries=db.queryForList("""
                select distinct n #>> '{config,kbId}' as kb
                from jsonb_array_elements(?::jsonb) n
                where n->>'type'='knowledgeRetrieval'
                and n #>> '{config,kbId}' is not null and not exists (
                    select from jsonb_array_elements(?::jsonb->'nodes') old
                    where old->>'type'='knowledgeRetrieval' and old->>'id'=n->>'id'
                    and old #> '{config,kbId}'=n #> '{config,kbId}')
                order by kb
                """,String.class,c.get("nodes").toString(),saved);
        for(String kb:libraries) {
            if(db.queryForList("""
                    select b.id from knowledge_base b join model_config m on m.id=b.embedding_model_id
                    where b.id::text=? and b.owner_id=? and not b.deleted and b.migration_target_id is null
                    and m.enabled and (m.disable_at is null or m.disable_at>clock_timestamp()) for share
                    """,Long.class,kb,owner).isEmpty()) throw new Failure(40001,"请选择本人可用的知识库");
        }
        for (var node:c.path("nodes")) {
            var model=node.at("/config/modelId");
            if ("parameterExtractor".equals(node.path("type").asText()) && !model.isMissingNode() && !model.isTextual())
                throw new Failure(40001,"提取器模型 ID 须为字符串");
        }
        var changes=db.queryForList("""
                select distinct n #>> '{config,modelId}' as model
                from jsonb_array_elements(?::jsonb) n
                where n->>'type' in ('llm','parameterExtractor','questionClassifier')
                  and n #>> '{config,modelId}' is not null and n #>> '{config,modelId}' <> ''
                  and not exists (
                    select from jsonb_array_elements(?::jsonb->'nodes') old
                    where old->>'type'=n->>'type' and old->>'id'=n->>'id'
                    and old #> '{config,modelId}'=n #> '{config,modelId}')
                order by model
                """,String.class,c.get("nodes").toString(),saved);
        for (String model:changes) {
            if (db.queryForList("""
                    select id from model_config where id::text=? and model_type='CHAT'
                    and enabled and disable_at is null for share
                    """,Long.class,model).isEmpty())
                throw new Failure(40001,"新增或更换节点时请选择可用聊天模型");
        }
    }
}
