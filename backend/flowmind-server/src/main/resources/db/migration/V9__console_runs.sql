-- V4 used an unnamed multi-column CHECK. Resolve the actual name from the table.
DO $$
DECLARE prior_name text;
BEGIN
    SELECT conname INTO STRICT prior_name FROM pg_constraint
    WHERE conrelid='workflow_run'::regclass AND contype='c'
      AND pg_get_constraintdef(oid) LIKE '%run_type%'
      AND pg_get_constraintdef(oid) LIKE '%api_key_id%';
    EXECUTE format('ALTER TABLE workflow_run DROP CONSTRAINT %I',prior_name);
END $$;
ALTER TABLE workflow_run ADD CONSTRAINT workflow_run_source_check CHECK (
    (run_type='DEBUG' AND canvas_version IS NOT NULL AND release_version IS NULL
        AND operator_id IS NOT NULL AND api_key_id IS NULL)
 OR (run_type='API' AND release_version IS NOT NULL AND canvas_version IS NULL
        AND api_key_id IS NOT NULL AND operator_id IS NULL)
 OR (run_type='CONSOLE' AND release_version IS NOT NULL AND canvas_version IS NULL
        AND operator_id IS NOT NULL AND api_key_id IS NULL)
);
