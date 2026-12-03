--liquibase formatted sql

--changeset platform-dashboard:0001-1 comment:Roles and permissions catalogue
CREATE TABLE roles (
    id          SMALLINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL,
    name        VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    CONSTRAINT ux_roles_code UNIQUE (code)
);

CREATE TABLE permissions (
    id          SMALLINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL,
    description VARCHAR(500),
    CONSTRAINT ux_permissions_code UNIQUE (code)
);

CREATE TABLE role_permissions (
    role_id       SMALLINT NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_id SMALLINT NOT NULL REFERENCES permissions (id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);
--rollback DROP TABLE role_permissions; DROP TABLE permissions; DROP TABLE roles;

--changeset platform-dashboard:0001-2 comment:Application users (Spring Security sign-in) and rotating refresh tokens
CREATE TABLE users (
    id                    UUID         NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    email                 VARCHAR(320) NOT NULL,
    password_hash         VARCHAR(255) NOT NULL,
    display_name          VARCHAR(200) NOT NULL,
    status                VARCHAR(16)  NOT NULL,
    failed_login_attempts INTEGER      NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ,
    password_changed_at   TIMESTAMPTZ,
    last_login_at         TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ux_users_email UNIQUE (email),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_users_email_lower CHECK (email = lower(email))
);

CREATE TABLE user_roles (
    user_id     UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role_id     SMALLINT    NOT NULL REFERENCES roles (id),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE refresh_tokens (
    id             UUID        NOT NULL DEFAULT uuidv7() PRIMARY KEY,
    user_id        UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    family_id      UUID        NOT NULL,
    token_hash     VARCHAR(64) NOT NULL,
    expires_at     TIMESTAMPTZ NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at     TIMESTAMPTZ,
    revoked_reason VARCHAR(32),
    replaced_by_id UUID,
    user_agent     VARCHAR(512),
    ip_address     VARCHAR(45),
    CONSTRAINT ux_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT ck_refresh_tokens_reason
        CHECK (revoked_reason IS NULL OR revoked_reason IN ('ROTATED', 'LOGOUT', 'REUSE_DETECTED', 'PASSWORD_CHANGED', 'USER_DISABLED'))
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX ix_refresh_tokens_expires ON refresh_tokens (expires_at);
--rollback DROP TABLE refresh_tokens; DROP TABLE user_roles; DROP TABLE users;

--changeset platform-dashboard:0001-3 comment:Seed roles and permissions
INSERT INTO permissions (code, description) VALUES
    ('integration:manage', 'Connect, reconnect and disconnect own platform connections; add and remove own accounts'),
    ('analytics:read',     'View own dashboards, metrics, content and metric definitions'),
    ('sync:run',           'Trigger manual synchronisation of own accounts'),
    ('sync:read',          'View own synchronisation history'),
    ('account:read-all',   'View metadata and sync status of all users'' accounts (no analytics)'),
    ('user:manage',        'Manage users, their status and roles'),
    ('audit:read',         'View the audit log');

INSERT INTO roles (code, name, description) VALUES
    ('USER',  'User',          'Default role for registered users'),
    ('ADMIN', 'Administrator', 'Full access including user management and the audit log');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p
    ON p.code IN ('integration:manage', 'analytics:read', 'sync:run', 'sync:read')
WHERE r.code = 'USER';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p WHERE r.code = 'ADMIN';
--rollback DELETE FROM role_permissions; DELETE FROM roles; DELETE FROM permissions;
