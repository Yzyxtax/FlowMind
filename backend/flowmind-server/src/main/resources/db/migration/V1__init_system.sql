CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE sys_user (
    id bigint PRIMARY KEY,
    username varchar(64) NOT NULL UNIQUE,
    password_hash text NOT NULL,
    role varchar(24) NOT NULL CHECK (role IN ('ADMIN','DEVELOPER')),
    enabled boolean NOT NULL DEFAULT true,
    deleted boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE model_config (
    id bigint PRIMARY KEY,
    name varchar(100) NOT NULL UNIQUE,
    model_type varchar(24) NOT NULL,
    model_name varchar(128) NOT NULL,
    base_url text NOT NULL,
    api_key_ciphertext text NOT NULL,
    key_version varchar(32) NOT NULL,
    timeout_ms integer NOT NULL CHECK (timeout_ms > 0),
    dimension integer,
    enabled boolean NOT NULL DEFAULT true,
    is_default boolean NOT NULL DEFAULT false,
    created_by bigint NOT NULL REFERENCES sys_user,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (NOT is_default OR enabled),
    CHECK ((model_type = 'CHAT' AND dimension IS NULL) OR
           (model_type = 'EMBEDDING' AND dimension IS NOT NULL AND dimension = 1024))
);
CREATE UNIQUE INDEX model_default ON model_config(model_type) WHERE is_default;
CREATE UNIQUE INDEX embedding_enabled ON model_config(model_type)
    WHERE enabled AND model_type = 'EMBEDDING';
