CREATE TABLE workflow_run (
    id bigint PRIMARY KEY,
    trace_id varchar(64) NOT NULL UNIQUE,
    app_id bigint NOT NULL,
    owner_id bigint NOT NULL,
    app_name varchar(100) NOT NULL,
    run_type varchar(24) NOT NULL,
    canvas_version bigint CHECK (canvas_version >= 0),
    release_version integer CHECK (release_version > 0),
    operator_id bigint,
    api_key_id bigint,
    status varchar(24) NOT NULL CHECK (status IN ('RUNNING','SUCCEEDED','FAILED','CANCELLED')),
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    duration_ms bigint CHECK (duration_ms >= 0),
    total_tokens bigint CHECK (total_tokens >= 0),
    error_code varchar(64),
    error_message text,
    CHECK ((run_type = 'DEBUG' AND canvas_version IS NOT NULL AND release_version IS NULL
            AND operator_id IS NOT NULL AND api_key_id IS NULL) OR
           (run_type = 'API' AND release_version IS NOT NULL AND canvas_version IS NULL
            AND api_key_id IS NOT NULL AND operator_id IS NULL))
);
CREATE INDEX app_runs ON workflow_run(app_id, started_at DESC, id DESC);
CREATE INDEX run_cleanup ON workflow_run(finished_at);

CREATE TABLE workflow_node_run (
    id bigint PRIMARY KEY,
    run_id bigint NOT NULL REFERENCES workflow_run ON DELETE CASCADE,
    node_id varchar(128) NOT NULL,
    node_type varchar(64) NOT NULL,
    sequence_no integer NOT NULL,
    status varchar(24) NOT NULL CHECK (status IN ('SUCCEEDED','FAILED','SKIPPED','CANCELLED')),
    started_at timestamptz,
    finished_at timestamptz NOT NULL,
    duration_ms bigint NOT NULL CHECK (duration_ms >= 0 AND (started_at IS NOT NULL OR duration_ms = 0)),
    inputs jsonb,
    outputs jsonb,
    usage jsonb,
    error_code varchar(64),
    error_message text,
    UNIQUE (run_id, node_id),
    UNIQUE (run_id, sequence_no)
);
CREATE INDEX node_cleanup ON workflow_node_run(finished_at);
