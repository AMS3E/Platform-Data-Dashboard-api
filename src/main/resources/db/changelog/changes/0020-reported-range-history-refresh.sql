--liquibase formatted sql

--changeset platform-dashboard:0020-1 comment:Days the platform actually returned per sync job, beside the days it was asked for
-- First and last day with daily values in the job's daily-analytics step (YouTube: the channel's daily metrics). Null
-- when the platform returned no daily values, or for jobs without a daily step (statistics refreshes).
ALTER TABLE sync_jobs ADD COLUMN reported_from DATE, ADD COLUMN reported_to DATE;
ALTER TABLE sync_jobs ADD CONSTRAINT ck_sync_jobs_reported_range CHECK (reported_from IS NULL OR reported_to IS NULL
    OR reported_from <= reported_to);
--rollback ALTER TABLE sync_jobs DROP CONSTRAINT ck_sync_jobs_reported_range; ALTER TABLE sync_jobs DROP COLUMN reported_from, DROP COLUMN reported_to;

--changeset platform-dashboard:0020-2 comment:History refresh jobs re-read older daily analytics that platforms revise (analytics track)
ALTER TABLE sync_jobs DROP CONSTRAINT ck_sync_jobs_type;
ALTER TABLE sync_jobs ADD CONSTRAINT ck_sync_jobs_type CHECK (job_type IN
    ('ACCOUNT_METRICS', 'CHANNEL_STATISTICS', 'CONTENT_METRICS', 'BACKFILL', 'HISTORY_REFRESH', 'TOKEN_VALIDATION',
     'RETENTION_PURGE'));
--rollback DELETE FROM sync_jobs WHERE job_type = 'HISTORY_REFRESH'; ALTER TABLE sync_jobs DROP CONSTRAINT ck_sync_jobs_type; ALTER TABLE sync_jobs ADD CONSTRAINT ck_sync_jobs_type CHECK (job_type IN ('ACCOUNT_METRICS', 'CHANNEL_STATISTICS', 'CONTENT_METRICS', 'BACKFILL', 'TOKEN_VALIDATION', 'RETENTION_PURGE'));
