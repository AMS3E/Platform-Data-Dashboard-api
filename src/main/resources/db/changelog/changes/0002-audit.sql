--liquibase formatted sql

--changeset platform-dashboard:0002-1 comment:Append-only security audit trail
CREATE TABLE audit_logs (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor_type    VARCHAR(24)  NOT NULL,
    actor_user_id UUID,
    action        VARCHAR(64)  NOT NULL,
    target_type   VARCHAR(32),
    target_id     VARCHAR(64),
    outcome       VARCHAR(16)  NOT NULL,
    request_id    VARCHAR(64),
    ip_address    VARCHAR(45),
    user_agent    VARCHAR(512),
    details       TEXT         NOT NULL DEFAULT '{}',
    CONSTRAINT ck_audit_logs_actor_type CHECK (actor_type IN ('USER', 'SYSTEM', 'PLATFORM_CALLBACK')),
    CONSTRAINT ck_audit_logs_outcome CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED'))
);
CREATE INDEX ix_audit_logs_target ON audit_logs (target_type, target_id, occurred_at DESC);
CREATE INDEX ix_audit_logs_actor ON audit_logs (actor_user_id, occurred_at DESC);
CREATE INDEX ix_audit_logs_occurred ON audit_logs (occurred_at);
--rollback DROP TABLE audit_logs;
