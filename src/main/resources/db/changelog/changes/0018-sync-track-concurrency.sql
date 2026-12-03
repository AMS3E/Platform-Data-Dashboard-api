--liquibase formatted sql

--changeset platform-dashboard:0018-1 comment:One queued or running job per account and track, so current statistics and analytics run independently
-- STATISTICS: channel statistics and video statistics (YouTube Data API). ANALYTICS: daily analytics, history imports
-- and everything else. STORED: PostgreSQL 18 makes generated columns virtual by default, and those cannot be indexed.
ALTER TABLE sync_jobs ADD COLUMN sync_track VARCHAR(16) GENERATED ALWAYS AS (
    CASE WHEN job_type IN ('CHANNEL_STATISTICS', 'CONTENT_METRICS') THEN 'STATISTICS' ELSE 'ANALYTICS' END) STORED;
DROP INDEX ux_sync_jobs_active_account;
CREATE UNIQUE INDEX ux_sync_jobs_active_account ON sync_jobs (platform_account_id, sync_track)
    WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL;
--rollback UPDATE sync_jobs SET status = 'CANCELLED', finished_at = now(), updated_at = now(), locked_by = NULL, locked_until = NULL WHERE status IN ('QUEUED', 'RUNNING') AND sync_track = 'STATISTICS' AND platform_account_id IN (SELECT platform_account_id FROM sync_jobs WHERE status IN ('QUEUED', 'RUNNING') AND sync_track = 'ANALYTICS'); DROP INDEX ux_sync_jobs_active_account; CREATE UNIQUE INDEX ux_sync_jobs_active_account ON sync_jobs (platform_account_id) WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL; ALTER TABLE sync_jobs DROP COLUMN sync_track;

--changeset platform-dashboard:0018-2 comment:YouTube per-video engagement per day, watch time by traffic source, card metrics
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(2, 'youtube.video.period_likes', 'likes', 'YOUTUBE_ANALYTICS_V2', 'Likes in period',
 'Likes the video received in the selected period (likes removed in that period are subtracted by YouTube).', 'ENGAGEMENT', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 310, 'Daily values are kept for the last two years.'),
(2, 'youtube.video.period_comments', 'comments', 'YOUTUBE_ANALYTICS_V2', 'Comments in period',
 'Comments posted on the video in the selected period.', 'ENGAGEMENT', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 320, 'Daily values are kept for the last two years.'),
(2, 'youtube.video.period_shares', 'shares', 'YOUTUBE_ANALYTICS_V2', 'Shares in period',
 'Times the video was shared through YouTube''s Share button in the selected period.', 'ENGAGEMENT', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 330, 'Daily values are kept for the last two years.'),
(2, 'youtube.video.period_subscribers_lost', 'subscribersLost', 'YOUTUBE_ANALYTICS_V2', 'Subscribers lost in period',
 'Subscriptions cancelled on the video''s watch page in the selected period.', 'AUDIENCE', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 340, 'Daily values are kept for the last two years.'),
(2, 'youtube.watch_time_by_traffic_source', 'estimatedMinutesWatched', 'YOUTUBE_ANALYTICS_V2', 'Watch time by traffic source',
 'Estimated minutes watched, broken down by how viewers found the videos.', 'TRAFFIC', 'ACCOUNT', 'FLOW', 'SUM', 'MINUTES', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', 'insightTrafficSourceType', FALSE, 350, NULL),
(2, 'youtube.card_impressions', 'cardImpressions', 'YOUTUBE_ANALYTICS_V2', 'Card impressions',
 'Times cards were shown on the channel''s videos.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 360, NULL),
(2, 'youtube.card_clicks', 'cardClicks', 'YOUTUBE_ANALYTICS_V2', 'Card clicks',
 'Times cards on the channel''s videos were clicked.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 370, NULL),
(2, 'youtube.card_teaser_impressions', 'cardTeaserImpressions', 'YOUTUBE_ANALYTICS_V2', 'Card teaser impressions',
 'Times card teasers were shown on the channel''s videos.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 380, NULL),
(2, 'youtube.card_teaser_clicks', 'cardTeaserClicks', 'YOUTUBE_ANALYTICS_V2', 'Card teaser clicks',
 'Times card teasers on the channel''s videos were clicked.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 390, NULL);
--rollback DELETE FROM metric_definitions WHERE platform_id = 2 AND code IN ('youtube.video.period_likes', 'youtube.video.period_comments', 'youtube.video.period_shares', 'youtube.video.period_subscribers_lost', 'youtube.watch_time_by_traffic_source', 'youtube.card_impressions', 'youtube.card_clicks', 'youtube.card_teaser_impressions', 'youtube.card_teaser_clicks');
