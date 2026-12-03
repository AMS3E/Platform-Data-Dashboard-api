--liquibase formatted sql

--changeset platform-dashboard:0019-1 comment:Per account and data category: what was asked for, how far the platform has published, how late it publishes
CREATE TABLE account_data_availability (
    platform_account_id     UUID         NOT NULL REFERENCES platform_accounts (id) ON DELETE CASCADE,
    -- A platform's data category (YouTube: channel_daily, traffic, cards, video_daily, impressions; others: daily).
    category                VARCHAR(32)  NOT NULL,
    -- Days asked for by the last sync job that read this category (a history import may span several calls).
    last_requested_from     DATE,
    last_requested_to       DATE,
    last_sync_job_id        UUID,
    last_checked_at         TIMESTAMPTZ  NOT NULL,
    last_success_at         TIMESTAMPTZ,
    last_error              VARCHAR(500),
    -- Stored days of the category after the last check (never days the platform did not return).
    earliest_available_date DATE,
    latest_available_date   DATE,
    -- Median time between the end of a day (platform time zone) and its first arrival, over recent days that arrived
    -- after the day before them; null until enough days have been observed.
    typical_lag_minutes     INTEGER,
    lag_samples             INTEGER      NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_account_data_availability PRIMARY KEY (platform_account_id, category),
    CONSTRAINT ck_account_data_availability_lag CHECK (typical_lag_minutes IS NULL OR typical_lag_minutes >= 0),
    CONSTRAINT ck_account_data_availability_range CHECK (last_requested_from IS NULL OR last_requested_to IS NULL
        OR last_requested_from <= last_requested_to)
);
--rollback DROP TABLE account_data_availability;
