--liquibase formatted sql

--changeset platform-dashboard:0024-1 comment:TikTok engagements (likes + comments + shares of the public videos, summed by the dashboard)
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_derived, is_headline,
    display_order, notes) VALUES
(3, 'tiktok.total_engagements', 'like_count,comment_count,share_count', 'TIKTOK_DISPLAY_V2', 'Engagement',
 'Likes, comments and shares of the account''s public videos together.', 'ENGAGEMENT', 'ACCOUNT', 'GAUGE', 'LAST',
 'COUNT', '{INSTANT}', 'AUTHORIZED', '{video.list}', NULL, TRUE, TRUE, 30,
 'Computed by the dashboard from TikTok''s per-video like, comment and share counts, recorded only when the whole public video list was read and every count was returned. Private and deleted videos are not included. The engagement rate shown with it is engagements divided by the views of the same videos on the same day.');
--rollback DELETE FROM metric_definitions WHERE platform_id = 3 AND code = 'tiktok.total_engagements';

--changeset platform-dashboard:0024-2 comment:TikTok names as in the analytics prompt; the measured daily changes get names of their own
UPDATE metric_definitions SET display_name = 'Total videos', updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.public_videos';
UPDATE metric_definitions SET display_name = 'Video views', updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.total_video_views';
UPDATE metric_definitions SET display_name = 'Views gained', updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.video_views';
UPDATE metric_definitions SET display_name = 'Likes gained', updated_at = now()
WHERE platform_id = 3 AND code = 'tiktok.likes';
--rollback UPDATE metric_definitions SET display_name = 'Public videos' WHERE platform_id = 3 AND code = 'tiktok.public_videos';
--rollback UPDATE metric_definitions SET display_name = 'Views of public videos' WHERE platform_id = 3 AND code = 'tiktok.total_video_views';
--rollback UPDATE metric_definitions SET display_name = 'Video views' WHERE platform_id = 3 AND code = 'tiktok.video_views';
--rollback UPDATE metric_definitions SET display_name = 'Likes' WHERE platform_id = 3 AND code = 'tiktok.likes';

--changeset platform-dashboard:0024-3 comment:TikTok headlines (overview KPIs, the platform page's account table) are its totals; the measured daily changes stay available
UPDATE metric_definitions SET is_headline = (code IN ('tiktok.followers', 'tiktok.total_video_views', 'tiktok.total_engagements', 'tiktok.total_likes')),
    updated_at = now()
WHERE platform_id = 3 AND scope = 'ACCOUNT';
--rollback UPDATE metric_definitions SET is_headline = (code IN ('tiktok.followers', 'tiktok.video_views', 'tiktok.likes', 'tiktok.total_engagements')) WHERE platform_id = 3 AND scope = 'ACCOUNT';
