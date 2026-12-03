--liquibase formatted sql

--changeset platform-dashboard:0017-1 comment:Current statistics of an account's content (videos) as their own track; channel details
ALTER TABLE platform_accounts
    ADD COLUMN content_statistics_synced_at    TIMESTAMPTZ,
    ADD COLUMN content_statistics_attempted_at TIMESTAMPTZ,
    ADD COLUMN content_statistics_error        VARCHAR(500),
    ADD COLUMN description                     TEXT,
    ADD COLUMN country_code                    VARCHAR(2),
    ADD COLUMN platform_created_on             DATE;
--rollback ALTER TABLE platform_accounts DROP COLUMN content_statistics_synced_at, DROP COLUMN content_statistics_attempted_at, DROP COLUMN content_statistics_error, DROP COLUMN description, DROP COLUMN country_code, DROP COLUMN platform_created_on;

--changeset platform-dashboard:0017-2 comment:Video details from the platform's content API (YouTube Data API videos.list)
ALTER TABLE content_items
    ADD COLUMN description            TEXT,
    ADD COLUMN duration_seconds       INTEGER,
    ADD COLUMN privacy_status         VARCHAR(16),
    ADD COLUMN live_scheduled_at      TIMESTAMPTZ,
    ADD COLUMN live_started_at        TIMESTAMPTZ,
    ADD COLUMN live_ended_at          TIMESTAMPTZ,
    -- True when the type comes from the platform's own lists (YouTube: the channel's videos, Shorts and live lists);
    -- such a type is not replaced by one inferred from analytics.
    ADD COLUMN content_type_confirmed BOOLEAN NOT NULL DEFAULT false,
    ADD CONSTRAINT ck_content_items_duration CHECK (duration_seconds IS NULL OR duration_seconds >= 0);
--rollback ALTER TABLE content_items DROP CONSTRAINT ck_content_items_duration, DROP COLUMN description, DROP COLUMN duration_seconds, DROP COLUMN privacy_status, DROP COLUMN live_scheduled_at, DROP COLUMN live_started_at, DROP COLUMN live_ended_at, DROP COLUMN content_type_confirmed;
