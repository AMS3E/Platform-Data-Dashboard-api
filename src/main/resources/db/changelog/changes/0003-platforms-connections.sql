--liquibase formatted sql

--changeset platform-dashboard:0003-1 comment:Supported platforms with pinned API versions
CREATE TABLE platforms (
    id                     SMALLINT    NOT NULL PRIMARY KEY,
    code                   VARCHAR(32) NOT NULL,
    display_name           VARCHAR(64) NOT NULL,
    api_version            VARCHAR(32),
    supports_public_access BOOLEAN     NOT NULL DEFAULT FALSE,
    enabled                BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ux_platforms_code UNIQUE (code),
    CONSTRAINT ck_platforms_code CHECK (code IN ('FACEBOOK', 'YOUTUBE', 'TIKTOK', 'GOOGLE_ANALYTICS'))
);
INSERT INTO platforms (id, code, display_name, api_version, supports_public_access) VALUES
    (1, 'FACEBOOK',         'Facebook',           'v27.0',   FALSE),
    (2, 'YOUTUBE',          'YouTube',            'v3 + v2', TRUE),
    (3, 'TIKTOK',           'TikTok',             'v1.3',    FALSE),
    (4, 'GOOGLE_ANALYTICS', 'Google Analytics 4', 'v1beta',  FALSE);
--rollback DROP TABLE platforms;

--changeset platform-dashboard:0003-2 comment:Platform connections (one OAuth grant each, owned by a user)
CREATE TABLE platform_connections (
    id                 UUID         NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    platform_id        SMALLINT     NOT NULL REFERENCES platforms (id),
    owner_user_id      UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    external_user_id   VARCHAR(255) NOT NULL,
    external_user_name VARCHAR(255),
    granted_scopes     TEXT[]       NOT NULL DEFAULT '{}',
    status             VARCHAR(32)  NOT NULL,
    status_reason      VARCHAR(500),
    connected_at       TIMESTAMPTZ  NOT NULL,
    last_validated_at  TIMESTAMPTZ,
    disconnected_at    TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_platform_connections_status
        CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED', 'INSUFFICIENT_SCOPE', 'ERROR', 'DISCONNECTED'))
);
CREATE UNIQUE INDEX ux_platform_connections_identity
    ON platform_connections (platform_id, owner_user_id, external_user_id)
    WHERE status <> 'DISCONNECTED';
CREATE INDEX ix_platform_connections_owner ON platform_connections (owner_user_id, platform_id);
--rollback DROP TABLE platform_connections;

--changeset platform-dashboard:0003-3 comment:Short-lived OAuth states (hashed state, encrypted PKCE verifier, browser binding)
CREATE TABLE oauth_states (
    state_hash        VARCHAR(64)  NOT NULL PRIMARY KEY,
    user_id           UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    platform_id       SMALLINT     NOT NULL REFERENCES platforms (id),
    purpose           VARCHAR(16)  NOT NULL,
    connection_id     UUID         REFERENCES platform_connections (id) ON DELETE CASCADE,
    code_verifier_enc BYTEA,
    binding_hash      VARCHAR(64)  NOT NULL,
    requested_scopes  TEXT[]       NOT NULL DEFAULT '{}',
    redirect_uri      VARCHAR(512) NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at        TIMESTAMPTZ  NOT NULL,
    consumed_at       TIMESTAMPTZ,
    CONSTRAINT ck_oauth_states_purpose CHECK (purpose IN ('CONNECT', 'RECONNECT'))
);
CREATE INDEX ix_oauth_states_expires_at ON oauth_states (expires_at);
--rollback DROP TABLE oauth_states;
