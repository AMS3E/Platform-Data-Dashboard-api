--liquibase formatted sql

--changeset platform-dashboard:0025-1 comment:Remember me: a sign-in without it gets a browser-session refresh cookie, kept through rotation
ALTER TABLE refresh_tokens ADD COLUMN persistent BOOLEAN NOT NULL DEFAULT TRUE;
--rollback ALTER TABLE refresh_tokens DROP COLUMN persistent;
