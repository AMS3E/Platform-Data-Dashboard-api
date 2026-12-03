--liquibase formatted sql

--changeset platform-dashboard:0013-1 comment:Latest day with daily values per account (platforms publish with a delay)
ALTER TABLE platform_accounts ADD COLUMN data_available_through DATE;
UPDATE platform_accounts a SET data_available_through = (
    SELECT max(m.period_end) FROM account_metrics m WHERE m.platform_account_id = a.id AND m.period_type = 'DAY');
--rollback ALTER TABLE platform_accounts DROP COLUMN data_available_through;
