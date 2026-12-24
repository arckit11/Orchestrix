-- Document pipeline, a history of execution attempts and a registry of live workers

CREATE TABLE documents (
    id          UUID         PRIMARY KEY,
    tenant_id   VARCHAR(255) NOT NULL,
    workflow_id UUID         NOT NULL UNIQUE REFERENCES workflows (id) ON DELETE CASCADE,
    filename    VARCHAR(255) NOT NULL,
    size_bytes  BIGINT       NOT NULL,
    page_count  INT          NOT NULL,
    slow_motion BOOLEAN      NOT NULL DEFAULT FALSE,
    content     BYTEA        NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_documents_tenant_created ON documents (tenant_id, created_at DESC);

CREATE TABLE document_pages (
    document_id UUID  NOT NULL REFERENCES documents (id) ON DELETE CASCADE,
    page_number INT   NOT NULL,
    preview     BYTEA NOT NULL,
    PRIMARY KEY (document_id, page_number)
);

CREATE TABLE job_attempts (
    job_id      UUID         NOT NULL REFERENCES jobs (id) ON DELETE CASCADE,
    attempt     INT          NOT NULL,
    worker_id   VARCHAR(255) NOT NULL,
    started_at  TIMESTAMPTZ  NOT NULL,
    finished_at TIMESTAMPTZ,
    outcome     VARCHAR(32),
    error       TEXT,
    PRIMARY KEY (job_id, attempt),
    CONSTRAINT chk_job_attempts_outcome CHECK (outcome IN ('COMPLETED', 'FAILED', 'LOST'))
);

CREATE TABLE workers (
    id              VARCHAR(255) PRIMARY KEY,
    started_at      TIMESTAMPTZ  NOT NULL,
    last_seen_at    TIMESTAMPTZ  NOT NULL,
    crash_requested BOOLEAN      NOT NULL DEFAULT FALSE
);
