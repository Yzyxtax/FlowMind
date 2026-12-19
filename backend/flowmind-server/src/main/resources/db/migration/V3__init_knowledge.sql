CREATE TABLE knowledge_base (
    id bigint PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user,
    name varchar(100) NOT NULL,
    description text,
    embedding_model_id bigint NOT NULL REFERENCES model_config,
    deleted boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX kb_owner ON knowledge_base(owner_id, updated_at DESC, id DESC) WHERE NOT deleted;

CREATE TABLE knowledge_document (
    id bigint PRIMARY KEY,
    kb_id bigint NOT NULL REFERENCES knowledge_base,
    original_filename text NOT NULL,
    storage_path text NOT NULL UNIQUE,
    file_type varchar(16) NOT NULL CHECK (file_type IN ('pdf','docx','txt','md')),
    file_size bigint NOT NULL CHECK (file_size BETWEEN 1 AND 52428800),
    file_hash char(64) NOT NULL CHECK (file_hash ~ '^[A-Fa-f0-9]{64}$'),
    status varchar(24) NOT NULL DEFAULT 'UPLOADED'
        CHECK (status IN ('UPLOADED','PARSING','CHUNKING','EMBEDDING','READY','FAILED')),
    error_message text,
    deleted boolean NOT NULL DEFAULT false,
    chunk_size integer NOT NULL DEFAULT 500,
    chunk_overlap integer NOT NULL DEFAULT 100 CHECK (chunk_overlap >= 0 AND chunk_overlap < chunk_size),
    attempt integer NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (kb_id, id)
);
CREATE INDEX kb_documents ON knowledge_document(kb_id, created_at DESC) WHERE NOT deleted;

CREATE TABLE knowledge_chunk (
    id bigint PRIMARY KEY,
    kb_id bigint NOT NULL,
    document_id bigint NOT NULL,
    chunk_index integer NOT NULL CHECK (chunk_index >= 0),
    content text NOT NULL CHECK (btrim(content) <> ''),
    embedding vector(1024) NOT NULL CHECK (vector_norm(embedding) > 0),
    metadata jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (document_id, chunk_index),
    FOREIGN KEY (kb_id, document_id) REFERENCES knowledge_document(kb_id, id) ON DELETE CASCADE
);
CREATE INDEX kb_chunks ON knowledge_chunk(kb_id, document_id);
