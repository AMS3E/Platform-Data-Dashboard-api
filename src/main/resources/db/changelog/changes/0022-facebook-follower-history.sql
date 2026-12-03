--liquibase formatted sql

--changeset platform-dashboard:0022-1 comment:Facebook Followers have daily history from Page Insights (page_follows)
UPDATE metric_definitions
SET notes = 'Past days: the follower count at the end of each Pacific day from Page Insights (page_follows, up to two years). Today: the Page''s followers_count, read at each synchronisation.'
WHERE platform_id = 1 AND code = 'facebook.followers';
--rollback UPDATE metric_definitions SET notes = 'Snapshot taken at each synchronisation; history starts when the Page is added.' WHERE platform_id = 1 AND code = 'facebook.followers';
