CREATE TABLE app (
    id bigint PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user,
    name varchar(100) NOT NULL,
    description text,
    active_release_version integer,
    deleted boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX app_owner ON app(owner_id, updated_at DESC, id DESC) WHERE NOT deleted;

CREATE TABLE app_canvas (
    id bigint PRIMARY KEY,
    app_id bigint NOT NULL UNIQUE REFERENCES app,
    canvas_json jsonb NOT NULL CHECK (jsonb_typeof(canvas_json) = 'object'),
    canvas_version bigint NOT NULL DEFAULT 0 CHECK (canvas_version >= 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE app_release (
    id bigint PRIMARY KEY,
    app_id bigint NOT NULL REFERENCES app,
    release_version integer NOT NULL CHECK (release_version > 0),
    source_canvas_version bigint NOT NULL CHECK (source_canvas_version >= 0),
    canvas_json jsonb NOT NULL CHECK (jsonb_typeof(canvas_json) = 'object'),
    published_by bigint NOT NULL REFERENCES sys_user,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (app_id, release_version)
);

CREATE TABLE app_api_key (
    id bigint PRIMARY KEY,
    app_id bigint NOT NULL REFERENCES app,
    name varchar(100) NOT NULL,
    key_prefix varchar(20) NOT NULL,
    key_digest bytea NOT NULL UNIQUE,
    revoked_at timestamptz,
    qpm_limit integer NOT NULL DEFAULT 60 CHECK (qpm_limit > 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX key_list ON app_api_key(app_id, created_at DESC);
ALTER TABLE app ADD FOREIGN KEY (id, active_release_version)
    REFERENCES app_release(app_id, release_version);
