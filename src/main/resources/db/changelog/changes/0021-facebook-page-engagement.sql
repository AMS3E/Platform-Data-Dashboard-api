--liquibase formatted sql

--changeset platform-dashboard:0021-1 comment:Facebook Page metrics: reactions by type, call-to-action clicks, video view time (Graph API v27.0 Page Insights)
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(1, 'facebook.reactions_by_type', 'page_actions_post_reactions_total', 'META_GRAPH_INSIGHTS', 'Reactions by type',
 'Reactions to the Page''s posts on a day, per reaction type.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{read_insights}', 'reaction_type', FALSE, 100,
 'Read from the same response as Reactions; the types are stored as Meta names them (for example like, love, wow, haha, sorry, anger). Meta counts "care" reactions as "like".'),
(1, 'facebook.cta_clicks', 'page_total_actions', 'META_GRAPH_INSIGHTS', 'Call-to-action clicks',
 'Clicks on the Page''s contact info and call-to-action button.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{read_insights}', NULL, FALSE, 110, NULL),
(1, 'facebook.video_view_time', 'page_video_view_time', 'META_GRAPH_INSIGHTS', 'Video view time',
 'Total time people viewed the Page''s videos on a day.', 'WATCH_TIME', 'ACCOUNT', 'FLOW', 'SUM', 'SECONDS', '{DAY}', 'AUTHORIZED',
 '{read_insights}', NULL, FALSE, 120, 'Meta reports milliseconds; stored in seconds.');
--rollback DELETE FROM metric_definitions WHERE platform_id = 1 AND code IN ('facebook.reactions_by_type', 'facebook.cta_clicks', 'facebook.video_view_time');
