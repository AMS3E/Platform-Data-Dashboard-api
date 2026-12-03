--liquibase formatted sql

--changeset platform-dashboard:0004-1 comment:Platform accounts (Page, channel, TikTok account, GA4 property), owned per user
CREATE TABLE platform_accounts (
    id                      UUID          NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    owner_user_id           UUID          NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    platform_id             SMALLINT      NOT NULL REFERENCES platforms (id),
    connection_id           UUID          REFERENCES platform_connections (id) ON DELETE SET NULL,
    external_account_id     VARCHAR(255)  NOT NULL,
    external_parent_id      VARCHAR(255),
    account_type            VARCHAR(32)   NOT NULL,
    access_mode             VARCHAR(16)   NOT NULL,
    display_name            VARCHAR(255)  NOT NULL,
    handle                  VARCHAR(255),
    avatar_url              VARCHAR(2048),
    reporting_timezone      VARCHAR(64)   NOT NULL,
    currency_code           VARCHAR(3),
    status                  VARCHAR(32)   NOT NULL,
    status_reason           VARCHAR(500),
    available_permissions   TEXT[]        NOT NULL DEFAULT '{}',
    history_available_from  DATE,
    last_sync_at            TIMESTAMPTZ,
    last_successful_sync_at TIMESTAMPTZ,
    removed_at              TIMESTAMPTZ,
    created_at              TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version                 BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_platform_accounts_type
        CHECK (account_type IN ('FACEBOOK_PAGE', 'YOUTUBE_CHANNEL', 'TIKTOK_ACCOUNT', 'GA4_PROPERTY')),
    CONSTRAINT ck_platform_accounts_access_mode CHECK (access_mode IN ('PUBLIC', 'AUTHORIZED')),
    CONSTRAINT ck_platform_accounts_status
        CHECK (status IN ('ACTIVE', 'PAUSED', 'NEEDS_REAUTH', 'PERMISSION_MISSING', 'SYNC_FAILING', 'REMOVED')),
    CONSTRAINT ck_platform_accounts_public_has_no_connection
        CHECK (access_mode = 'AUTHORIZED' OR connection_id IS NULL)
);
-- Prevents duplicate accounts within the ownership scope (one user, one platform, one external id).
CREATE UNIQUE INDEX ux_platform_accounts_owner_external
    ON platform_accounts (owner_user_id, platform_id, external_account_id)
    WHERE removed_at IS NULL;
CREATE INDEX ix_platform_accounts_connection ON platform_accounts (connection_id);
CREATE INDEX ix_platform_accounts_owner ON platform_accounts (owner_user_id, platform_id) WHERE removed_at IS NULL;
--rollback DROP TABLE platform_accounts;

--changeset platform-dashboard:0004-2 comment:Encrypted OAuth credentials, kept apart from account information
CREATE TABLE oauth_credentials (
    id                       UUID        NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    connection_id            UUID        NOT NULL REFERENCES platform_connections (id) ON DELETE CASCADE,
    platform_account_id      UUID        REFERENCES platform_accounts (id) ON DELETE CASCADE,
    kind                     VARCHAR(16) NOT NULL,
    access_token_enc         BYTEA       NOT NULL,
    refresh_token_enc        BYTEA,
    access_token_expires_at  TIMESTAMPTZ,
    refresh_token_expires_at TIMESTAMPTZ,
    scopes                   TEXT[]      NOT NULL DEFAULT '{}',
    key_version              SMALLINT    NOT NULL,
    last_refreshed_at        TIMESTAMPTZ,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    version                  BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT ck_oauth_credentials_kind CHECK (kind IN ('USER', 'PAGE'))
);
CREATE UNIQUE INDEX ux_oauth_credentials_subject
    ON oauth_credentials (connection_id, platform_account_id, kind) NULLS NOT DISTINCT;
--rollback DROP TABLE oauth_credentials;

--changeset platform-dashboard:0004-3 comment:Meta data-deletion requests (status page by confirmation code)
CREATE TABLE data_deletion_requests (
    id                UUID         NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    platform_id       SMALLINT     NOT NULL REFERENCES platforms (id),
    external_user_id  VARCHAR(255) NOT NULL,
    confirmation_code VARCHAR(64)  NOT NULL,
    status            VARCHAR(16)  NOT NULL,
    requested_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at      TIMESTAMPTZ,
    CONSTRAINT ux_data_deletion_requests_code UNIQUE (confirmation_code),
    CONSTRAINT ck_data_deletion_requests_status CHECK (status IN ('RECEIVED', 'COMPLETED', 'FAILED'))
);
--rollback DROP TABLE data_deletion_requests;
