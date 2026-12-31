CREATE TABLE migration_preview (
    id uuid PRIMARY KEY,
    kb_id bigint NOT NULL REFERENCES knowledge_base,
    owner_id bigint NOT NULL,
    attempt integer NOT NULL,
    fingerprint bytea NOT NULL,
    config_hash bytea NOT NULL,
    chunks bigint NOT NULL,
    fee text NOT NULL,
    seconds bigint,
    expires_at timestamptz NOT NULL DEFAULT now()+interval '10 minutes',
    started_at timestamptz,
    finished_at timestamptz,
    succeeded boolean
);
CREATE UNIQUE INDEX migration_batch ON migration_preview(kb_id,attempt) WHERE started_at IS NOT NULL;
CREATE INDEX preview_expiry ON migration_preview(expires_at) WHERE started_at IS NULL;
CREATE INDEX migration_history ON migration_preview(config_hash,finished_at DESC) WHERE succeeded;

-- Hash fixed-size per-chunk digests in worker order. No source text is retained.
CREATE FUNCTION migration_scope(k bigint, target bigint)
RETURNS TABLE(fingerprint bytea, config_hash bytea, chunks bigint, documents bigint, tokens bigint)
LANGUAGE sql STABLE AS $$
WITH parts AS (
    SELECT c.id,d.id AS doc_id,
        sha256(convert_to(jsonb_build_array(c.id,d.id,c.content)::text,'UTF8')) AS digest,
        length(c.content) AS chars,
        length(regexp_replace(c.content,'[^一-鿿]','','g')) AS han
    FROM knowledge_chunk c JOIN knowledge_document d ON d.id=c.document_id
    WHERE c.kb_id=k AND NOT d.deleted AND d.status='READY'
), totals AS (
    SELECT sha256(string_agg(digest,''::bytea ORDER BY id)) AS scope,
        count(*) AS n,count(DISTINCT doc_id) AS docs,sum(han+(chars-han+3)/4) AS estimated
    FROM parts
)
SELECT sha256(convert_to(jsonb_build_array(b.embedding_model_id,b.migration_attempt,
    m.id,m.name,m.model_name,m.base_url,m.unit_price,m.currency,m.token_unit,t.scope)::text,'UTF8')),
    sha256(convert_to(jsonb_build_array(m.id,m.model_name,m.base_url,m.timeout_ms)::text,'UTF8')),
    t.n,t.docs,t.estimated
FROM knowledge_base b JOIN model_config m ON m.id=target CROSS JOIN totals t
WHERE b.id=k AND t.n>0
$$;
