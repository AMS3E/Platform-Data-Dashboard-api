--liquibase formatted sql

--changeset platform-dashboard:0010-1 comment:Show lifetime views and public video count as YouTube headline metrics (also available for public channels)
UPDATE metric_definitions SET is_headline = TRUE, updated_at = now()
WHERE platform_id = 2 AND code IN ('youtube.channel.total_views', 'youtube.channel.video_count');
--rollback UPDATE metric_definitions SET is_headline = FALSE, updated_at = now() WHERE platform_id = 2 AND code IN ('youtube.channel.total_views', 'youtube.channel.video_count');
