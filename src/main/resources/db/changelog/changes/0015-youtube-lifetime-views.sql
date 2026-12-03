--liquibase formatted sql

--changeset platform-dashboard:0015-1 comment:YouTube lifetime views from YouTube Analytics (all videos) beside the public-videos count
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(2, 'youtube.lifetime_views', 'views', 'YOUTUBE_ANALYTICS_V2', 'Lifetime views (all videos)',
 'Views of all the channel''s videos since it was created, including private and deleted ones, as YouTube Analytics reports them (the figure YouTube Studio uses).',
 'VIEWS', 'ACCOUNT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 25,
 'Counts the days YouTube has published (about two days behind). Recorded at every sync.');
UPDATE metric_definitions
SET display_name = 'Lifetime views (public videos)',
    description = 'Total views of the channel''s public videos, as the YouTube Data API reports them (private and deleted videos are not included).'
WHERE platform_id = 2 AND code = 'youtube.channel.total_views';
--rollback DELETE FROM metric_definitions WHERE platform_id = 2 AND code = 'youtube.lifetime_views'; UPDATE metric_definitions SET display_name = 'Lifetime views' WHERE platform_id = 2 AND code = 'youtube.channel.total_views';
