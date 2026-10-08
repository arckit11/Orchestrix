-- ============================================================================
-- V1__create_jobs_table.sql
-- Flyway migration: Creates the core jobs table for Orchestrix Phase 1
-- ============================================================================

CREATE TABLE IF NOT EXISTS jobs (
    id              UUID            PRIMARY KEY,
    tenant_id       VARCHAR(255)    NOT NULL,
    type            VARCHAR(255)    NOT NULL,
    payload         JSONB           NOT NULL,
    status          VARCHAR(50)     NOT NULL DEFAULT 'CREATED',
    priority        VARCHAR(50)     NOT NULL DEFAULT 'NORMAL',
    scheduled_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    version         BIGINT          NOT NULL DEFAULT 0,

    -- Database-level constraints to enforce enum validity
    CONSTRAINT chk_jobs_status CHECK (
        status IN ('CREATED', 'QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'RETRYING', 'CANCELLED', 'DEAD_LETTER')
    ),
    CONSTRAINT chk_jobs_priority CHECK (
        priority IN ('LOW', 'NORMAL', 'HIGH', 'CRITICAL')
    )
);

-- ============================================================================
-- Indexes for common query patterns
-- ============================================================================

-- Filter jobs by status (queue draining, dashboard filtering)
CREATE INDEX idx_jobs_status ON jobs (status);

-- Filter jobs by tenant isolation
CREATE INDEX idx_jobs_tenant_id ON jobs (tenant_id);

-- Filter/sort by creation time (listing, pagination, auditing)
CREATE INDEX idx_jobs_created_at ON jobs (created_at);

-- Scheduled job polling: find CREATED jobs with a scheduled_at in the past
CREATE INDEX idx_jobs_scheduled_at ON jobs (scheduled_at)
    WHERE scheduled_at IS NOT NULL;

-- Composite: tenant + status (most common dashboard/API query)
CREATE INDEX idx_jobs_tenant_status ON jobs (tenant_id, status);

-- Composite: status + priority (worker dispatch ordering)
CREATE INDEX idx_jobs_status_priority ON jobs (status, priority);

COMMENT ON TABLE jobs IS 'Core job definitions and state for the Orchestrix orchestration platform';
COMMENT ON COLUMN jobs.id IS 'Unique job identifier (UUID v7 or v4)';
COMMENT ON COLUMN jobs.tenant_id IS 'Tenant isolation identifier';
COMMENT ON COLUMN jobs.type IS 'Job type discriminator (e.g., email.send, report.generate)';
COMMENT ON COLUMN jobs.payload IS 'Arbitrary JSON payload for job execution';
COMMENT ON COLUMN jobs.status IS 'Current lifecycle state of the job';
COMMENT ON COLUMN jobs.priority IS 'Execution priority tier';
COMMENT ON COLUMN jobs.scheduled_at IS 'Optional future execution time; NULL means execute immediately';
COMMENT ON COLUMN jobs.version IS 'Optimistic locking version counter';
