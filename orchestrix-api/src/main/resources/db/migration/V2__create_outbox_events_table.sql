-- ============================================================================
-- V2__create_outbox_events_table.sql
-- Flyway migration: Creates the outbox_events table for Orchestrix Phase 3
-- Transactional Outbox Pattern
-- ============================================================================

CREATE TABLE IF NOT EXISTS outbox_events (
    id              UUID            PRIMARY KEY,
    aggregate_type  VARCHAR(64)     NOT NULL,
    aggregate_id    UUID            NOT NULL,
    event_type      VARCHAR(64)     NOT NULL,
    payload         JSONB           NOT NULL,
    status          VARCHAR(32)     NOT NULL DEFAULT 'PENDING',
    attempts        INT             NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMPTZ,

    CONSTRAINT chk_outbox_events_status CHECK (
        status IN ('PENDING', 'PUBLISHED', 'FAILED')
    )
);

-- ============================================================================
-- Indexes for outbox processing
-- ============================================================================

-- Primary polling index: Find pending events ordered by creation time
CREATE INDEX idx_outbox_events_status_created_at
    ON outbox_events (status, created_at);

-- Aggregate lookup index: Track outbox events for a specific domain entity
CREATE INDEX idx_outbox_events_aggregate
    ON outbox_events (aggregate_type, aggregate_id);

COMMENT ON TABLE outbox_events IS 'Transactional outbox table ensuring at-least-once event delivery to Kafka';
COMMENT ON COLUMN outbox_events.id IS 'Unique identifier of the outbox event record';
COMMENT ON COLUMN outbox_events.aggregate_type IS 'Domain aggregate discriminator (e.g., JOB)';
COMMENT ON COLUMN outbox_events.aggregate_id IS 'ID of the aggregate root (e.g., job ID)';
COMMENT ON COLUMN outbox_events.event_type IS 'Event discriminator (e.g., JOB_SUBMITTED)';
COMMENT ON COLUMN outbox_events.payload IS 'Serialized event payload formatted as JSONB';
COMMENT ON COLUMN outbox_events.status IS 'Publication status: PENDING, PUBLISHED, or FAILED';
COMMENT ON COLUMN outbox_events.attempts IS 'Number of publication attempts recorded by outbox publisher';
COMMENT ON COLUMN outbox_events.created_at IS 'Timestamp when the outbox record was written atomically with the aggregate';
COMMENT ON COLUMN outbox_events.published_at IS 'Timestamp when Kafka producer acknowledged publication';
