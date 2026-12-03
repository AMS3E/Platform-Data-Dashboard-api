--liquibase formatted sql

--changeset platform-dashboard:0014-1 comment:Hourly samples of live counters (subscribers, followers, lifetime views), kept for a week
CREATE TABLE account_metric_samples (
    platform_account_id  UUID           NOT NULL REFERENCES platform_accounts (id) ON DELETE CASCADE,
    metric_definition_id INTEGER        NOT NULL REFERENCES metric_definitions (id),
    hour_start           TIMESTAMPTZ    NOT NULL,
    sampled_at           TIMESTAMPTZ    NOT NULL,
    value                NUMERIC(20, 4) NOT NULL,
    access_basis         VARCHAR(16)    NOT NULL,
    PRIMARY KEY (platform_account_id, metric_definition_id, hour_start),
    CONSTRAINT ck_account_metric_samples_access CHECK (access_basis IN ('PUBLIC', 'AUTHORIZED'))
);
CREATE INDEX ix_account_metric_samples_sampled ON account_metric_samples (sampled_at);
-- Start with the daily snapshots of the last week (one value per day, at the time it was last collected).
INSERT INTO account_metric_samples (platform_account_id, metric_definition_id, hour_start, sampled_at, value, access_basis)
SELECT platform_account_id, metric_definition_id, date_trunc('hour', collected_at), collected_at, value, access_basis
FROM account_metrics
WHERE period_type = 'INSTANT' AND dimension_key = '' AND collected_at > now() - INTERVAL '7 days'
ON CONFLICT DO NOTHING;
--rollback DROP TABLE account_metric_samples;
