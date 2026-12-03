--liquibase formatted sql

--changeset platform-dashboard:0005-1 comment:Metric catalogue with aggregation semantics
CREATE TABLE metric_definitions (
    id                 INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    platform_id        SMALLINT     NOT NULL REFERENCES platforms (id),
    code               VARCHAR(100) NOT NULL,
    api_name           VARCHAR(100) NOT NULL,
    source_api         VARCHAR(48)  NOT NULL,
    display_name       VARCHAR(100) NOT NULL,
    description        TEXT         NOT NULL,
    category           VARCHAR(32)  NOT NULL,
    scope              VARCHAR(16)  NOT NULL,
    kind               VARCHAR(16)  NOT NULL,
    aggregation        VARCHAR(16)  NOT NULL,
    unit               VARCHAR(16)  NOT NULL,
    supported_periods  TEXT[]       NOT NULL,
    access_requirement VARCHAR(16)  NOT NULL,
    required_scopes    TEXT[]       NOT NULL DEFAULT '{}',
    numerator_code     VARCHAR(100),
    denominator_code   VARCHAR(100),
    dimension_key      VARCHAR(64),
    is_derived         BOOLEAN      NOT NULL DEFAULT FALSE,
    is_headline        BOOLEAN      NOT NULL DEFAULT FALSE,
    display_order      INTEGER      NOT NULL DEFAULT 100,
    introduced_on      DATE,
    deprecated_on      DATE,
    notes              TEXT,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ux_metric_definitions_code UNIQUE (platform_id, code),
    CONSTRAINT ck_metric_definitions_category CHECK (category IN
        ('AUDIENCE', 'VIEWS', 'UNIQUE_REACH', 'ENGAGEMENT', 'WATCH_TIME', 'TRAFFIC', 'KEY_EVENTS', 'CONTENT_INVENTORY')),
    CONSTRAINT ck_metric_definitions_scope CHECK (scope IN ('ACCOUNT', 'CONTENT')),
    CONSTRAINT ck_metric_definitions_kind CHECK (kind IN ('GAUGE', 'FLOW')),
    CONSTRAINT ck_metric_definitions_aggregation CHECK (aggregation IN ('SUM', 'LAST', 'NON_ADDITIVE', 'RATIO')),
    CONSTRAINT ck_metric_definitions_unit CHECK (unit IN ('COUNT', 'SECONDS', 'MINUTES', 'RATIO', 'CURRENCY')),
    CONSTRAINT ck_metric_definitions_access CHECK (access_requirement IN ('PUBLIC', 'AUTHORIZED')),
    CONSTRAINT ck_metric_definitions_ratio
        CHECK (aggregation <> 'RATIO' OR (numerator_code IS NOT NULL AND denominator_code IS NOT NULL))
);
--rollback DROP TABLE metric_definitions;

--changeset platform-dashboard:0005-2 comment:Account-level metric history (natural-key upserts prevent duplicates)
CREATE TABLE account_metrics (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    platform_account_id  UUID           NOT NULL REFERENCES platform_accounts (id) ON DELETE CASCADE,
    metric_definition_id INTEGER        NOT NULL REFERENCES metric_definitions (id),
    period_type          VARCHAR(16)    NOT NULL,
    period_start         DATE           NOT NULL,
    period_end           DATE           NOT NULL,
    dimension_key        VARCHAR(64)    NOT NULL DEFAULT '',
    dimension_value      VARCHAR(255)   NOT NULL DEFAULT '',
    value                NUMERIC(20, 4) NOT NULL,
    access_basis         VARCHAR(16)    NOT NULL,
    quality_flags        TEXT[]         NOT NULL DEFAULT '{}',
    first_collected_at   TIMESTAMPTZ    NOT NULL,
    collected_at         TIMESTAMPTZ    NOT NULL,
    sync_job_id          UUID,
    CONSTRAINT ck_account_metrics_period CHECK (period_end >= period_start),
    CONSTRAINT ck_account_metrics_period_type
        CHECK (period_type IN ('INSTANT', 'DAY', 'WEEK', 'DAYS_28', 'MONTH', 'QUARTER', 'YEAR')),
    CONSTRAINT ck_account_metrics_access CHECK (access_basis IN ('PUBLIC', 'AUTHORIZED'))
);
CREATE UNIQUE INDEX ux_account_metrics_natural ON account_metrics
    (platform_account_id, metric_definition_id, period_type, period_start, period_end, dimension_key, dimension_value);
CREATE INDEX ix_account_metrics_public_collected ON account_metrics (collected_at) WHERE access_basis = 'PUBLIC';
--rollback DROP TABLE account_metrics;

--changeset platform-dashboard:0005-3 comment:Content items (videos, posts, page paths) and their metric history
CREATE TABLE content_items (
    id                    UUID          NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    platform_account_id   UUID          NOT NULL REFERENCES platform_accounts (id) ON DELETE CASCADE,
    external_content_id   VARCHAR(255)  NOT NULL,
    content_type          VARCHAR(16)   NOT NULL,
    title                 VARCHAR(1000),
    permalink             VARCHAR(2048),
    thumbnail_url         VARCHAR(2048),
    published_at          TIMESTAMPTZ,
    access_basis          VARCHAR(16)   NOT NULL,
    metadata_refreshed_at TIMESTAMPTZ   NOT NULL,
    removed_at            TIMESTAMPTZ,
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_content_items_external UNIQUE (platform_account_id, external_content_id),
    CONSTRAINT ck_content_items_type CHECK (content_type IN ('VIDEO', 'SHORT', 'POST', 'REEL', 'LIVE', 'WEB_PAGE')),
    CONSTRAINT ck_content_items_access CHECK (access_basis IN ('PUBLIC', 'AUTHORIZED'))
);

CREATE TABLE content_metrics (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    content_item_id      UUID           NOT NULL REFERENCES content_items (id) ON DELETE CASCADE,
    metric_definition_id INTEGER        NOT NULL REFERENCES metric_definitions (id),
    period_type          VARCHAR(16)    NOT NULL,
    period_start         DATE           NOT NULL,
    period_end           DATE           NOT NULL,
    value                NUMERIC(20, 4) NOT NULL,
    access_basis         VARCHAR(16)    NOT NULL,
    quality_flags        TEXT[]         NOT NULL DEFAULT '{}',
    first_collected_at   TIMESTAMPTZ    NOT NULL,
    collected_at         TIMESTAMPTZ    NOT NULL,
    sync_job_id          UUID,
    CONSTRAINT ck_content_metrics_period CHECK (period_end >= period_start),
    CONSTRAINT ck_content_metrics_period_type
        CHECK (period_type IN ('INSTANT', 'DAY', 'WEEK', 'DAYS_28', 'MONTH', 'QUARTER', 'YEAR')),
    CONSTRAINT ck_content_metrics_access CHECK (access_basis IN ('PUBLIC', 'AUTHORIZED'))
);
CREATE UNIQUE INDEX ux_content_metrics_natural ON content_metrics
    (content_item_id, metric_definition_id, period_type, period_start, period_end);
CREATE INDEX ix_content_metrics_public_collected ON content_metrics (collected_at) WHERE access_basis = 'PUBLIC';
--rollback DROP TABLE content_metrics; DROP TABLE content_items;

--changeset platform-dashboard:0005-4 comment:Sync jobs (also the work queue) and step logs
CREATE TABLE sync_jobs (
    id                   UUID          NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    owner_user_id        UUID          REFERENCES users (id) ON DELETE CASCADE,
    platform_account_id  UUID          REFERENCES platform_accounts (id) ON DELETE CASCADE,
    connection_id        UUID          REFERENCES platform_connections (id) ON DELETE CASCADE,
    platform_id          SMALLINT      REFERENCES platforms (id),
    job_type             VARCHAR(32)   NOT NULL,
    trigger              VARCHAR(16)   NOT NULL,
    status               VARCHAR(16)   NOT NULL,
    priority             SMALLINT      NOT NULL DEFAULT 0,
    requested_by_user_id UUID          REFERENCES users (id) ON DELETE SET NULL,
    range_start          DATE,
    range_end            DATE,
    cursor               TEXT,
    attempt              SMALLINT      NOT NULL DEFAULT 0,
    max_attempts         SMALLINT      NOT NULL DEFAULT 5,
    next_attempt_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    locked_by            VARCHAR(100),
    locked_until         TIMESTAMPTZ,
    started_at           TIMESTAMPTZ,
    finished_at          TIMESTAMPTZ,
    records_written      INTEGER       NOT NULL DEFAULT 0,
    api_calls            INTEGER       NOT NULL DEFAULT 0,
    quota_units          INTEGER       NOT NULL DEFAULT 0,
    error_code           VARCHAR(64),
    error_message        VARCHAR(1000),
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_sync_jobs_type CHECK (job_type IN
        ('ACCOUNT_METRICS', 'CONTENT_METRICS', 'BACKFILL', 'TOKEN_VALIDATION', 'RETENTION_PURGE')),
    CONSTRAINT ck_sync_jobs_trigger CHECK (trigger IN ('INITIAL', 'SCHEDULED', 'MANUAL', 'RETRY')),
    CONSTRAINT ck_sync_jobs_status CHECK (status IN
        ('QUEUED', 'RUNNING', 'SUCCEEDED', 'PARTIAL', 'FAILED', 'CANCELLED'))
);
-- At most one queued/running job per account and job type: duplicate prevention and a lock in one index.
CREATE UNIQUE INDEX ux_sync_jobs_active_account ON sync_jobs (platform_account_id, job_type)
    WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL;
CREATE UNIQUE INDEX ux_sync_jobs_active_connection ON sync_jobs (connection_id, job_type)
    WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NULL AND connection_id IS NOT NULL;
CREATE INDEX ix_sync_jobs_claim ON sync_jobs (status, next_attempt_at, priority DESC);
CREATE INDEX ix_sync_jobs_account_created ON sync_jobs (platform_account_id, created_at DESC);
CREATE INDEX ix_sync_jobs_owner_created ON sync_jobs (owner_user_id, created_at DESC);

CREATE TABLE sync_logs (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sync_job_id         UUID          NOT NULL REFERENCES sync_jobs (id) ON DELETE CASCADE,
    occurred_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    level               VARCHAR(8)    NOT NULL,
    event               VARCHAR(32)   NOT NULL,
    http_method         VARCHAR(8),
    endpoint            VARCHAR(255),
    http_status         INTEGER,
    platform_error_code VARCHAR(64),
    duration_ms         INTEGER,
    message             VARCHAR(1000),
    CONSTRAINT ck_sync_logs_level CHECK (level IN ('INFO', 'WARN', 'ERROR'))
);
CREATE INDEX ix_sync_logs_job ON sync_logs (sync_job_id, occurred_at);
CREATE INDEX ix_sync_logs_occurred ON sync_logs (occurred_at);
--rollback DROP TABLE sync_logs; DROP TABLE sync_jobs;
