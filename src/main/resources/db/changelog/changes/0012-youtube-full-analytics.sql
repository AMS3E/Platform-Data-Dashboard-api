--liquibase formatted sql

--changeset platform-dashboard:0012-1 comment:YouTube channel metrics: average percentage viewed, playlist adds and removes, dislikes, impressions
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(2, 'youtube.average_view_percentage', 'averageViewPercentage', 'YOUTUBE_ANALYTICS_V2', 'Average percentage viewed',
 'Average share of a video that viewers watched during a playback, as reported by YouTube.', 'WATCH_TIME', 'ACCOUNT', 'FLOW', 'NON_ADDITIVE', 'RATIO', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 75, 'An average: never summed or averaged across days; range values come from the API.'),
(2, 'youtube.dislikes', 'dislikes', 'YOUTUBE_ANALYTICS_V2', 'Dislikes',
 'Number of times users disliked videos in the period. Only the channel owner can see dislikes.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 105, NULL),
(2, 'youtube.videos_added_to_playlists', 'videosAddedToPlaylists', 'YOUTUBE_ANALYTICS_V2', 'Added to playlists',
 'Number of times videos were added to playlists in the period.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 125, NULL),
(2, 'youtube.videos_removed_from_playlists', 'videosRemovedFromPlaylists', 'YOUTUBE_ANALYTICS_V2', 'Removed from playlists',
 'Number of times videos were removed from playlists in the period.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 126, NULL),
(2, 'youtube.impressions', 'video_thumbnail_impressions', 'YOUTUBE_REPORTING_V1', 'Impressions',
 'Times the channel''s video thumbnails were shown to viewers on YouTube (shown for more than one second and at least half visible).', 'TRAFFIC', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 135, 'From the YouTube Reporting API daily reach reports: starts 30 days before the dashboard first requested them, and each day arrives about two days late. A day''s value is the total of YouTube''s per-video values for this channel.');
--rollback DELETE FROM metric_definitions WHERE platform_id = 2 AND code IN ('youtube.average_view_percentage', 'youtube.dislikes', 'youtube.videos_added_to_playlists', 'youtube.videos_removed_from_playlists', 'youtube.impressions');

--changeset platform-dashboard:0012-2 comment:YouTube per-video analytics (owner-authorized): daily views, watch time, subscribers and impressions; lifetime averages; daily click-through rate
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(2, 'youtube.video.period_views', 'views', 'YOUTUBE_ANALYTICS_V2', 'Views in period',
 'Views of the video in the selected period.', 'VIEWS', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 230, 'Daily values are kept for the last two years.'),
(2, 'youtube.video.period_watch_time', 'estimatedMinutesWatched', 'YOUTUBE_ANALYTICS_V2', 'Watch time in period',
 'Estimated minutes watched of the video in the selected period.', 'WATCH_TIME', 'CONTENT', 'FLOW', 'SUM', 'MINUTES', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 240, 'Daily values are kept for the last two years.'),
(2, 'youtube.video.period_subscribers_gained', 'subscribersGained', 'YOUTUBE_ANALYTICS_V2', 'Subscribers gained in period',
 'Subscriptions that started on the video''s watch page in the selected period.', 'AUDIENCE', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 250, 'Daily values are kept for the last two years.'),
(2, 'youtube.video.lifetime_watch_time', 'estimatedMinutesWatched', 'YOUTUBE_ANALYTICS_V2', 'Lifetime watch time',
 'Estimated minutes watched of the video since it was published.', 'WATCH_TIME', 'CONTENT', 'GAUGE', 'LAST', 'MINUTES', '{INSTANT}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 260, NULL),
(2, 'youtube.video.average_view_duration', 'averageViewDuration', 'YOUTUBE_ANALYTICS_V2', 'Average view duration',
 'Average length of the video''s playbacks since it was published, as reported by YouTube.', 'WATCH_TIME', 'CONTENT', 'GAUGE', 'LAST', 'SECONDS', '{INSTANT}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 270, 'Lifetime value from the API, never computed by the dashboard.'),
(2, 'youtube.video.average_view_percentage', 'averageViewPercentage', 'YOUTUBE_ANALYTICS_V2', 'Average percentage viewed',
 'Average share of the video watched during a playback since it was published, as reported by YouTube.', 'WATCH_TIME', 'CONTENT', 'GAUGE', 'LAST', 'RATIO', '{INSTANT}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 280, 'Lifetime value from the API, never computed by the dashboard.'),
(2, 'youtube.video.period_impressions', 'video_thumbnail_impressions', 'YOUTUBE_REPORTING_V1', 'Impressions in period',
 'Times the video''s thumbnail was shown to viewers on YouTube in the selected period.', 'TRAFFIC', 'CONTENT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 290, 'From the YouTube Reporting API daily reach reports.'),
(2, 'youtube.video.impressions_ctr', 'video_thumbnail_impressions_ctr', 'YOUTUBE_REPORTING_V1', 'Impressions click-through rate',
 'Share of the video''s thumbnail impressions that led to a view, for one day, as reported by YouTube.', 'TRAFFIC', 'CONTENT', 'FLOW', 'NON_ADDITIVE', 'RATIO', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/yt-analytics.readonly}', NULL, FALSE, 300, 'Shown for the latest reported day: YouTube policy does not allow the dashboard to calculate a rate over several days.');
--rollback DELETE FROM metric_definitions WHERE platform_id = 2 AND code IN ('youtube.video.period_views', 'youtube.video.period_watch_time', 'youtube.video.period_subscribers_gained', 'youtube.video.lifetime_watch_time', 'youtube.video.average_view_duration', 'youtube.video.average_view_percentage', 'youtube.video.period_impressions', 'youtube.video.impressions_ctr');

--changeset platform-dashboard:0012-3 comment:Per-account synchronisation state (platform report jobs, report watermarks, backfill version)
CREATE TABLE platform_account_sync_state (
    platform_account_id UUID          NOT NULL REFERENCES platform_accounts (id) ON DELETE CASCADE,
    state_key           VARCHAR(100)  NOT NULL,
    state_value         VARCHAR(1000) NOT NULL,
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (platform_account_id, state_key)
);
--rollback DROP TABLE platform_account_sync_state;
