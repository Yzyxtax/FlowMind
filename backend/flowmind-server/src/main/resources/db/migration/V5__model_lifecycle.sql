DROP INDEX embedding_enabled;
ALTER TABLE model_config
    ADD COLUMN disable_at timestamptz,
    ADD COLUMN disable_reason text,
    ADD COLUMN plan_version bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT default_not_retiring CHECK (NOT is_default OR disable_at IS NULL);

-- V4 allowed disabling the default while other chat configurations stayed active.
WITH missing AS (
    SELECT DISTINCT ON (model_type) id FROM model_config m
    WHERE enabled AND NOT EXISTS (
        SELECT 1 FROM model_config d WHERE d.model_type=m.model_type AND d.is_default
    )
    ORDER BY model_type, created_at, id
)
UPDATE model_config SET is_default=true WHERE id IN (SELECT id FROM missing);
