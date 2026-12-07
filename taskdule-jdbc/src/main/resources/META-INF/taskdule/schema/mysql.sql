-- Taskdule schema for mysql, table prefix 'taskdule_'.
-- Use it with taskdule.jdbc.initialize-schema=false, for example as a Flyway or Liquibase migration.
-- For another prefix, replace every 'taskdule_' (at most 12 characters).

-- taskdule_jobs
CREATE TABLE taskdule_jobs (
    id VARCHAR(36) NOT NULL,
    job_type VARCHAR(255) NOT NULL,
    job_name VARCHAR(255),
    payload LONGTEXT,
    result LONGTEXT,
    status VARCHAR(32) NOT NULL,
    queue_name VARCHAR(100) NOT NULL,
    priority INTEGER NOT NULL,
    attempt_count INTEGER NOT NULL,
    max_attempts INTEGER NOT NULL,
    timeout_seconds INTEGER,
    idempotency_key VARCHAR(512),
    correlation_id VARCHAR(255),
    available_at DATETIME(6) NOT NULL,
    lease_owner VARCHAR(255),
    lease_until DATETIME(6),
    execution_token VARCHAR(36),
    lock_version INTEGER NOT NULL,
    last_error LONGTEXT,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    started_at DATETIME(6),
    completed_at DATETIME(6),
    CONSTRAINT taskdule_jobs_pk PRIMARY KEY (id)
);
CREATE INDEX taskdule_jobs_claim_idx ON taskdule_jobs (status, priority DESC, available_at, id, queue_name);
CREATE INDEX taskdule_jobs_claimq_idx ON taskdule_jobs (status, queue_name, priority DESC, available_at, id);
CREATE INDEX taskdule_jobs_due_idx ON taskdule_jobs (status, available_at);
CREATE INDEX taskdule_jobs_lease_idx ON taskdule_jobs (status, lease_until);
CREATE UNIQUE INDEX taskdule_jobs_idem_uk ON taskdule_jobs (idempotency_key);
CREATE INDEX taskdule_jobs_corr_idx ON taskdule_jobs (correlation_id);
CREATE INDEX taskdule_jobs_created_idx ON taskdule_jobs (created_at, id);
CREATE INDEX taskdule_jobs_done_idx ON taskdule_jobs (status, completed_at);

-- taskdule_job_attempts
CREATE TABLE taskdule_job_attempts (
    id VARCHAR(36) NOT NULL,
    job_id VARCHAR(36) NOT NULL,
    attempt INTEGER NOT NULL,
    worker_id VARCHAR(255),
    outcome VARCHAR(32) NOT NULL,
    error LONGTEXT,
    started_at DATETIME(6),
    finished_at DATETIME(6) NOT NULL,
    CONSTRAINT taskdule_att_pk PRIMARY KEY (id)
);
CREATE INDEX taskdule_att_job_idx ON taskdule_job_attempts (job_id);

-- taskdule_recurring_jobs
CREATE TABLE taskdule_recurring_jobs (
    id VARCHAR(255) NOT NULL,
    job_type VARCHAR(255) NOT NULL,
    payload LONGTEXT,
    schedule_expression VARCHAR(255) NOT NULL,
    zone_id VARCHAR(64) NOT NULL,
    misfire_policy VARCHAR(32) NOT NULL,
    overlap_policy VARCHAR(32) NOT NULL,
    paused INTEGER NOT NULL,
    next_run_at DATETIME(6) NOT NULL,
    last_run_at DATETIME(6),
    last_job_id VARCHAR(36),
    lock_version INTEGER NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT taskdule_rec_pk PRIMARY KEY (id)
);
CREATE INDEX taskdule_rec_due_idx ON taskdule_recurring_jobs (paused, next_run_at);
