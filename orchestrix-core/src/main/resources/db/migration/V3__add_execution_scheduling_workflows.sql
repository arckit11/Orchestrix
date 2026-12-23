-- Execution tracking, idempotency, retries, delayed/cron scheduling and workflow DAGs

ALTER TABLE jobs
    ADD COLUMN idempotency_key VARCHAR(255),
    ADD COLUMN request_hash    VARCHAR(64),
    ADD COLUMN correlation_id  VARCHAR(255),
    ADD COLUMN attempts        INT NOT NULL DEFAULT 0,
    ADD COLUMN max_attempts    INT NOT NULL DEFAULT 3,
    ADD COLUMN next_retry_at   TIMESTAMPTZ,
    ADD COLUMN dispatched_at   TIMESTAMPTZ,
    ADD COLUMN worker_id       VARCHAR(255),
    ADD COLUMN heartbeat_at    TIMESTAMPTZ,
    ADD COLUMN last_error      TEXT,
    ADD COLUMN result          JSONB,
    ADD COLUMN workflow_id     UUID,
    ADD COLUMN step_name       VARCHAR(255);

-- Jobs that already exist and are not scheduled for later had their outbox event written at creation
UPDATE jobs SET dispatched_at = created_at
 WHERE scheduled_at IS NULL OR scheduled_at <= NOW() OR status <> 'CREATED';

-- Future-scheduled jobs were published immediately before this migration; leave them as dispatched too
UPDATE jobs j SET dispatched_at = j.created_at
 WHERE j.dispatched_at IS NULL
   AND EXISTS (SELECT 1 FROM outbox_events o WHERE o.aggregate_id = j.id);

CREATE UNIQUE INDEX uq_jobs_tenant_idempotency_key
    ON jobs (tenant_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX idx_jobs_due_dispatch
    ON jobs (created_at) WHERE status = 'CREATED' AND dispatched_at IS NULL;
CREATE INDEX idx_jobs_due_retry
    ON jobs (next_retry_at) WHERE status = 'RETRYING';
CREATE INDEX idx_jobs_running_heartbeat
    ON jobs (heartbeat_at) WHERE status = 'RUNNING';
CREATE INDEX idx_jobs_workflow_id
    ON jobs (workflow_id) WHERE workflow_id IS NOT NULL;

CREATE TABLE workflows (
    id          UUID         PRIMARY KEY,
    tenant_id   VARCHAR(255) NOT NULL,
    name        VARCHAR(255) NOT NULL,
    status      VARCHAR(32)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_workflows_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'))
);
CREATE INDEX idx_workflows_status ON workflows (status);

ALTER TABLE jobs ADD CONSTRAINT fk_jobs_workflow FOREIGN KEY (workflow_id) REFERENCES workflows (id) ON DELETE CASCADE;

CREATE TABLE job_dependencies (
    job_id            UUID NOT NULL REFERENCES jobs (id) ON DELETE CASCADE,
    depends_on_job_id UUID NOT NULL REFERENCES jobs (id) ON DELETE CASCADE,
    PRIMARY KEY (job_id, depends_on_job_id)
);

CREATE TABLE job_schedules (
    id              UUID         PRIMARY KEY,
    tenant_id       VARCHAR(255) NOT NULL,
    name            VARCHAR(255) NOT NULL,
    job_type        VARCHAR(255) NOT NULL,
    payload         JSONB        NOT NULL,
    priority        VARCHAR(50)  NOT NULL,
    cron_expression VARCHAR(120) NOT NULL,
    time_zone       VARCHAR(64)  NOT NULL,
    max_attempts    INT          NOT NULL DEFAULT 3,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    next_fire_at    TIMESTAMPTZ,
    last_fired_at   TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_job_schedules_tenant_name UNIQUE (tenant_id, name)
);
CREATE INDEX idx_job_schedules_due ON job_schedules (next_fire_at) WHERE enabled;
