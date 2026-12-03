--liquibase formatted sql

--changeset platform-dashboard:0016-1 comment:Channel statistics and daily analytics tracked separately per account
ALTER TABLE platform_accounts
    ADD COLUMN statistics_synced_at    TIMESTAMPTZ,
    ADD COLUMN statistics_attempted_at TIMESTAMPTZ,
    ADD COLUMN statistics_error        VARCHAR(500),
    ADD COLUMN analytics_synced_at     TIMESTAMPTZ,
    ADD COLUMN analytics_error         VARCHAR(500),
    ADD COLUMN latest_reported_date    DATE,
    ADD COLUMN pending_reporting_from  DATE,
    ADD COLUMN pending_reporting_to    DATE;
-- Until the next run, both tracks count from the last sync (each run so far read both).
UPDATE platform_accounts
SET statistics_synced_at = last_successful_sync_at,
    statistics_attempted_at = last_sync_at,
    analytics_synced_at = CASE WHEN access_mode = 'AUTHORIZED' THEN last_successful_sync_at END,
    latest_reported_date = CASE WHEN access_mode = 'AUTHORIZED' THEN data_available_through END;
--rollback ALTER TABLE platform_accounts DROP COLUMN statistics_synced_at, DROP COLUMN statistics_attempted_at, DROP COLUMN statistics_error, DROP COLUMN analytics_synced_at, DROP COLUMN analytics_error, DROP COLUMN latest_reported_date, DROP COLUMN pending_reporting_from, DROP COLUMN pending_reporting_to;

--changeset platform-dashboard:0016-2 comment:Statistics-only sync jobs; at most one queued or running job per account
ALTER TABLE sync_jobs DROP CONSTRAINT ck_sync_jobs_type;
ALTER TABLE sync_jobs ADD CONSTRAINT ck_sync_jobs_type CHECK (job_type IN
    ('ACCOUNT_METRICS', 'CHANNEL_STATISTICS', 'CONTENT_METRICS', 'BACKFILL', 'TOKEN_VALIDATION', 'RETENTION_PURGE'));
-- Keep one active job per account (a running one first, else the oldest) before the index allows only one.
UPDATE sync_jobs SET status = 'CANCELLED', finished_at = now(), updated_at = now(), locked_by = NULL, locked_until = NULL
WHERE id IN (
    SELECT id FROM (
        SELECT id, row_number() OVER (PARTITION BY platform_account_id
            ORDER BY (status = 'RUNNING') DESC, created_at, id) AS position
        FROM sync_jobs
        WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL) ranked
    WHERE position > 1);
DROP INDEX ux_sync_jobs_active_account;
CREATE UNIQUE INDEX ux_sync_jobs_active_account ON sync_jobs (platform_account_id)
    WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL;
--rollback DROP INDEX ux_sync_jobs_active_account; CREATE UNIQUE INDEX ux_sync_jobs_active_account ON sync_jobs (platform_account_id, job_type) WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL; DELETE FROM sync_jobs WHERE job_type = 'CHANNEL_STATISTICS'; ALTER TABLE sync_jobs DROP CONSTRAINT ck_sync_jobs_type; ALTER TABLE sync_jobs ADD CONSTRAINT ck_sync_jobs_type CHECK (job_type IN ('ACCOUNT_METRICS', 'CONTENT_METRICS', 'BACKFILL', 'TOKEN_VALIDATION', 'RETENTION_PURGE'));
