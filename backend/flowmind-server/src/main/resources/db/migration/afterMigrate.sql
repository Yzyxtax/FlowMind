-- The external test database may not provision the development role.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'flowmind') THEN
        REVOKE ALL ON flyway_schema_history FROM flowmind;
        GRANT SELECT, INSERT, UPDATE, DELETE ON sys_user, model_config, app,
            app_canvas, app_api_key, knowledge_base, knowledge_document,
            knowledge_chunk, migration_preview, user_notice, workflow_run, workflow_node_run TO flowmind;
        REVOKE UPDATE, DELETE ON app_release FROM flowmind;
        GRANT SELECT, INSERT ON app_release TO flowmind;
    END IF;
END $$;
