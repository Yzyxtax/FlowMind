CREATE OR REPLACE FUNCTION notify_model_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    event text;
    prefix text;
    detail text;
BEGIN
    IF OLD.enabled AND NOT NEW.enabled THEN event := '已停用';
    ELSIF NEW.enabled AND NEW.disable_at IS NOT NULL AND OLD.disable_at IS NULL THEN event := '即将停用';
    ELSIF OLD.enabled AND OLD.disable_at IS NOT NULL AND NEW.enabled AND NEW.disable_at IS NULL THEN event := '已撤销停用';
    ELSE RETURN NEW;
    END IF;
    prefix := concat(NEW.id, '/', NEW.plan_version, '/', event, '/');
    detail := concat(NEW.name,' ',event,' · ',coalesce(NEW.disable_reason,OLD.disable_reason,'未填写原因'),
                     ' · ',coalesce(NEW.disable_at,statement_timestamp()));
    IF NEW.model_type='EMBEDDING' THEN
        INSERT INTO user_notice(recipient_id,event_key,body)
        SELECT owner_id,prefix||'kb/'||id,concat('知识库「',name,'」 · ',detail,
            CASE WHEN NOT NEW.enabled THEN '，已锁定，请迁移' ELSE '' END)
        FROM knowledge_base WHERE embedding_model_id=NEW.id AND NOT deleted
        ON CONFLICT DO NOTHING;
    ELSE
        INSERT INTO user_notice(recipient_id,event_key,body)
        WITH refs AS (
            SELECT a.id,a.owner_id,a.name,'草稿 v'||c.canvas_version AS label,c.canvas_json AS canvas
            FROM app a JOIN app_canvas c ON c.app_id=a.id WHERE NOT a.deleted
            UNION ALL
            SELECT a.id,a.owner_id,a.name,'线上 v'||r.release_version,r.canvas_json
            FROM app a JOIN app_release r ON r.app_id=a.id AND r.release_version=a.active_release_version WHERE NOT a.deleted
        )
        SELECT owner_id,prefix||'app/'||id,concat('应用「',name,'」 · ',detail,' · ',
            string_agg(concat(label,' 节点 ',n->>'name',' (',n->>'id',')'),'、' ORDER BY label,n->>'id'),
            CASE WHEN bool_or(label LIKE '线上%') AND event<>'已撤销停用' THEN '，请修改并重新发布' ELSE '' END)
        FROM refs CROSS JOIN LATERAL jsonb_array_elements(
            CASE WHEN jsonb_typeof(canvas->'nodes')='array' THEN canvas->'nodes' ELSE '[]'::jsonb END) n
        WHERE n->>'type' IN ('llm','parameterExtractor','questionClassifier') AND n#>>'{config,modelId}'=NEW.id::text
        GROUP BY id,owner_id,name ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE VIEW model_reference AS
WITH documents AS (
    SELECT a.id,a.owner_id,a.name,'DRAFT' AS source,c.canvas_version AS version,c.canvas_json AS canvas
    FROM app a JOIN app_canvas c ON c.app_id=a.id WHERE NOT a.deleted
    UNION ALL
    SELECT a.id,a.owner_id,a.name,CASE WHEN r.release_version=a.active_release_version THEN 'LIVE' ELSE 'HISTORY' END,
           r.release_version,r.canvas_json
    FROM app a JOIN app_release r ON r.app_id=a.id WHERE NOT a.deleted
)
SELECT DISTINCT m.id AS model_id,d.owner_id,d.id AS resource_id,d.name,d.source,d.version,
       n->>'id' AS node_id,n->>'name' AS node_name,k.name AS via
FROM documents d CROSS JOIN LATERAL jsonb_array_elements(
    CASE WHEN jsonb_typeof(canvas->'nodes')='array' THEN canvas->'nodes' ELSE '[]'::jsonb END) n
LEFT JOIN knowledge_base k ON n->>'type'='knowledgeRetrieval' AND k.id::text=n#>>'{config,kbId}'
    AND k.owner_id=d.owner_id AND NOT k.deleted
JOIN model_config m ON (m.model_type='CHAT' AND n->>'type' IN ('llm','parameterExtractor','questionClassifier') AND m.id::text=n#>>'{config,modelId}')
    OR m.id=k.embedding_model_id
UNION ALL
SELECT embedding_model_id,owner_id,id,name,'KB',NULL,NULL,NULL,NULL FROM knowledge_base WHERE NOT deleted;
