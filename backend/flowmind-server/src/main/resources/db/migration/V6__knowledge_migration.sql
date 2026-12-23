ALTER TABLE knowledge_base
    ADD migration_target_id bigint REFERENCES model_config,
    ADD migration_attempt integer NOT NULL DEFAULT 0,
    ADD migration_error text;
ALTER TABLE knowledge_chunk ADD pending_embedding vector(1024)
    CHECK (pending_embedding IS NULL OR vector_norm(pending_embedding)>0);

CREATE TABLE user_notice (
    recipient_id bigint NOT NULL REFERENCES sys_user,
    event_key text NOT NULL,
    body text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    PRIMARY KEY(recipient_id,event_key)
);

-- Capture the dependencies at each actual transition, including the expiry sweep.
CREATE FUNCTION notify_model_change() RETURNS trigger LANGUAGE plpgsql AS $$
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
        WHERE n->>'type'='llm' AND n#>>'{config,modelId}'=NEW.id::text
        GROUP BY id,owner_id,name ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER model_notice AFTER UPDATE OF enabled,disable_at ON model_config
FOR EACH ROW EXECUTE FUNCTION notify_model_change();
