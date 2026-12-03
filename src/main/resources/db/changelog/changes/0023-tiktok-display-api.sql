--liquibase formatted sql

--changeset platform-dashboard:0023-1 comment:TikTok moves to Login Kit + Display API v2 (current totals only). Business API metrics without a Display API source are removed with any values stored for them.
DELETE FROM account_metric_samples WHERE metric_definition_id IN
    (SELECT id FROM metric_definitions WHERE platform_id = 3
     AND code IN ('tiktok.profile_views', 'tiktok.comments', 'tiktok.shares', 'tiktok.video.reach'));
DELETE FROM account_metrics WHERE metric_definition_id IN
    (SELECT id FROM metric_definitions WHERE platform_id = 3
     AND code IN ('tiktok.profile_views', 'tiktok.comments', 'tiktok.shares', 'tiktok.video.reach'));
DELETE FROM content_metrics WHERE metric_definition_id IN
    (SELECT id FROM metric_definitions WHERE platform_id = 3
     AND code IN ('tiktok.profile_views', 'tiktok.comments', 'tiktok.shares', 'tiktok.video.reach'));
DELETE FROM metric_definitions WHERE platform_id = 3
    AND code IN ('tiktok.profile_views', 'tiktok.comments', 'tiktok.shares', 'tiktok.video.reach');
-- Daily values of the Business API are not comparable with the measured changes that replace them.
DELETE FROM account_metrics WHERE metric_definition_id IN
    (SELECT id FROM metric_definitions WHERE platform_id = 3 AND code IN ('tiktok.video_views', 'tiktok.likes'));
--rollback SELECT 1;

--changeset platform-dashboard:0023-2 comment:TikTok metric catalogue for the Display API v2
UPDATE metric_definitions SET api_name = 'follower_count', source_api = 'TIKTOK_DISPLAY_V2',
    description = 'Number of followers of the TikTok account.', required_scopes = '{user.info.stats}',
    notes = 'Current value from TikTok, read at each synchronisation and kept per UTC day; history starts when the account is first synchronised (TikTok''s Display API has no history).',
    updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.followers';

UPDATE metric_definitions SET api_name = 'view_count', source_api = 'TIKTOK_DISPLAY_V2', display_name = 'Video views',
    description = 'Views the account''s public videos gained on a day, measured by the dashboard.',
    required_scopes = '{video.list}', is_derived = TRUE, is_headline = TRUE, display_order = 20,
    notes = 'Measured by the dashboard, not reported by TikTok: the summed lifetime views of the public videos at the last synchronisation of a UTC day minus the same sum at the last synchronisation of the day before. Only days with a synchronisation on both ends have a value; history starts with the first synchronisation. Falls when a video is deleted or made private.',
    updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.video_views';

UPDATE metric_definitions SET api_name = 'likes_count', source_api = 'TIKTOK_DISPLAY_V2', display_name = 'Likes',
    description = 'Likes the account''s videos gained on a day, measured by the dashboard.',
    required_scopes = '{user.info.stats}', is_derived = TRUE, is_headline = TRUE, display_order = 40,
    notes = 'Measured by the dashboard, not reported by TikTok: the account''s total likes at the last synchronisation of a UTC day minus the total at the last synchronisation of the day before. Only days with a synchronisation on both ends have a value; history starts with the first synchronisation. Falls when likes are removed or videos are deleted.',
    updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.likes';

UPDATE metric_definitions SET api_name = 'view_count', source_api = 'TIKTOK_DISPLAY_V2',
    description = 'Lifetime views of the video (current total).', notes = NULL, updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.video.views';
UPDATE metric_definitions SET api_name = 'like_count', source_api = 'TIKTOK_DISPLAY_V2',
    description = 'Lifetime likes of the video (current total).', notes = NULL, updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.video.likes';
UPDATE metric_definitions SET api_name = 'comment_count', source_api = 'TIKTOK_DISPLAY_V2',
    description = 'Lifetime comments on the video (current total).', notes = NULL, updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.video.comments';
UPDATE metric_definitions SET api_name = 'share_count', source_api = 'TIKTOK_DISPLAY_V2',
    description = 'Lifetime shares of the video (current total).', notes = NULL, updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.video.shares';

INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_derived, is_headline,
    display_order, notes) VALUES
(3, 'tiktok.following', 'following_count', 'TIKTOK_DISPLAY_V2', 'Following',
 'Number of accounts the TikTok account follows.', 'AUDIENCE', 'ACCOUNT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{user.info.stats}', NULL, FALSE, FALSE, 15,
 'Current value from TikTok, kept per UTC day from the first synchronisation.'),
(3, 'tiktok.total_video_views', 'view_count', 'TIKTOK_DISPLAY_V2', 'Views of public videos',
 'Summed lifetime views of the account''s public videos.', 'VIEWS', 'ACCOUNT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{video.list}', NULL, TRUE, FALSE, 25,
 'Computed by the dashboard from TikTok''s per-video view counts, recorded only when the whole public video list was read. Private and deleted videos are not included.'),
(3, 'tiktok.total_likes', 'likes_count', 'TIKTOK_DISPLAY_V2', 'Total likes',
 'Total likes the account''s videos have received.', 'ENGAGEMENT', 'ACCOUNT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{user.info.stats}', NULL, FALSE, FALSE, 45,
 'Current value from TikTok, kept per UTC day from the first synchronisation.'),
(3, 'tiktok.public_videos', 'video_count', 'TIKTOK_DISPLAY_V2', 'Public videos',
 'Number of public videos the account has posted.', 'CONTENT_INVENTORY', 'ACCOUNT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{user.info.stats}', NULL, FALSE, FALSE, 60,
 'Current value from TikTok, kept per UTC day from the first synchronisation.');
--rollback DELETE FROM metric_definitions WHERE platform_id = 3 AND code IN ('tiktok.following', 'tiktok.total_video_views', 'tiktok.total_likes', 'tiktok.public_videos');

--changeset platform-dashboard:0023-3 comment:TikTok accounts store their reporting zone as UTC (the earlier code wrote Java's "Z", which browsers reject)
UPDATE platform_accounts SET reporting_timezone = 'UTC' WHERE platform_id = 3 AND reporting_timezone = 'Z';
--rollback SELECT 1;
