ALTER TABLE model_config
    ADD unit_price numeric,
    ADD currency varchar(3),
    ADD token_unit integer,
    ADD CHECK (num_nonnulls(unit_price,currency,token_unit)=0 OR
        (model_type='EMBEDDING' AND num_nonnulls(unit_price,currency,token_unit)=3
         AND unit_price>=0 AND unit_price<'Infinity'::numeric AND currency ~ '^[A-Z]{3}$' AND token_unit>0));

CREATE TABLE model_reminder (
    model_id bigint NOT NULL REFERENCES model_config,
    plan_version bigint NOT NULL,
    due_at timestamptz NOT NULL,
    status text NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','DONE','CANCELLED','FAILED')),
    failure text,
    PRIMARY KEY(model_id,plan_version,due_at)
);
CREATE INDEX reminder_due ON model_reminder(status,due_at);

CREATE FUNCTION cancel_model_reminders() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE model_reminder SET status='CANCELLED',failure=NULL
    WHERE model_id=NEW.id AND status IN ('PENDING','FAILED')
      AND (NOT NEW.enabled OR NEW.disable_at IS NULL OR plan_version<>NEW.plan_version);
    RETURN NEW;
END $$;
CREATE TRIGGER cancel_schedule AFTER UPDATE OF enabled,disable_at,plan_version ON model_config
FOR EACH ROW EXECUTE FUNCTION cancel_model_reminders();

-- Keep the source of every reference. Never expose canvas content through the view.
CREATE VIEW model_reference AS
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
JOIN model_config m ON (m.model_type='CHAT' AND n->>'type'='llm' AND m.id::text=n#>>'{config,modelId}')
    OR m.id=k.embedding_model_id
UNION ALL
SELECT embedding_model_id,owner_id,id,name,'KB',NULL,NULL,NULL,NULL FROM knowledge_base WHERE NOT deleted;

ALTER TABLE user_notice ADD targets text[], ADD deadline timestamptz;

-- Lock in the same order as lifecycle writes. The entire function is one transaction.
CREATE FUNCTION deliver_model_reminder(mid bigint,pv bigint,at_time timestamptz)
RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE
    m model_config%ROWTYPE;
BEGIN
    SELECT * INTO m FROM model_config WHERE id=mid FOR UPDATE;
    IF NOT m.enabled OR m.plan_version<>pv OR m.disable_at IS NULL OR m.disable_at<=clock_timestamp()
        OR at_time>clock_timestamp() OR at_time>=m.disable_at THEN RETURN false; END IF;
    UPDATE model_reminder SET status='DONE',failure=NULL
    WHERE model_id=mid AND plan_version=pv AND due_at=at_time AND status IN ('PENDING','FAILED');
    IF NOT FOUND THEN RETURN false; END IF;

    INSERT INTO user_notice(recipient_id,event_key,body,targets,deadline)
    SELECT owner_id,concat(mid,'/',pv,'/提醒/',extract(epoch from at_time)),
           concat(m.name,' 即将停用 · ',m.disable_reason,' · ',
               string_agg(DISTINCT CASE WHEN source='KB' THEN '知识库「'||name||'」'
                   ELSE concat('应用「',name,'」',CASE WHEN source='LIVE' THEN '线上' ELSE '草稿' END,
                       ' v',version,' 节点 ',node_name,' (',node_id,')') END,'、')),
           array_agg(DISTINCT concat(CASE WHEN source='KB' THEN 'kb/' ELSE 'app/' END,resource_id)),
           m.disable_at
    FROM model_reference WHERE model_id=mid AND source<>'HISTORY'
    GROUP BY owner_id ON CONFLICT DO NOTHING;
    RETURN true;
END $$;

DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname='flowmind') THEN
        GRANT SELECT,INSERT,UPDATE ON model_reminder TO flowmind;
        GRANT SELECT ON model_reference TO flowmind;
    END IF;
END $$;
