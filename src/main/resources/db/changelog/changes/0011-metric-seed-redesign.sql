--liquibase formatted sql

--changeset platform-dashboard:0011-1 comment:GA4 total users and daily breakdowns (traffic acquisition, landing pages, events)
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(4, 'ga4.total_users', 'totalUsers', 'GA4_DATA_V1BETA', 'Total users',
 'Number of distinct users who logged at least one event, engaged or not.', 'UNIQUE_REACH', 'ACCOUNT', 'FLOW', 'NON_ADDITIVE', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/analytics.readonly}', NULL, TRUE, 5, 'Users are de-duplicated across days: range values are queried from Google Analytics for the exact range, never summed.'),
(4, 'ga4.sessions_by_source_medium', 'sessions', 'GA4_DATA_V1BETA', 'Sessions by source / medium',
 'Sessions broken down by the source and medium that started them.', 'TRAFFIC', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/analytics.readonly}', 'sessionSourceMedium', FALSE, 125, 'Only the largest rows of each day are stored.'),
(4, 'ga4.sessions_by_landing_page', 'sessions', 'GA4_DATA_V1BETA', 'Sessions by landing page',
 'Sessions broken down by the first page viewed in the session.', 'TRAFFIC', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/analytics.readonly}', 'landingPage', FALSE, 130, 'Only the largest rows of each day are stored.'),
(4, 'ga4.events_by_name', 'eventCount', 'GA4_DATA_V1BETA', 'Events by name',
 'Number of events broken down by event name.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{https://www.googleapis.com/auth/analytics.readonly}', 'eventName', FALSE, 135, 'Only the largest rows of each day are stored.');
--rollback DELETE FROM metric_definitions WHERE platform_id = 4 AND code IN ('ga4.total_users', 'ga4.sessions_by_source_medium', 'ga4.sessions_by_landing_page', 'ga4.events_by_name');

--changeset platform-dashboard:0011-2 comment:Facebook daily reactions and per-post comments and shares
INSERT INTO metric_definitions (platform_id, code, api_name, source_api, display_name, description, category, scope, kind,
    aggregation, unit, supported_periods, access_requirement, required_scopes, dimension_key, is_headline, display_order, notes) VALUES
(1, 'facebook.reactions', 'page_actions_post_reactions_total', 'META_GRAPH_INSIGHTS', 'Reactions',
 'Reactions (like, love, wow, haha, sorry, anger) on the Page''s posts.', 'ENGAGEMENT', 'ACCOUNT', 'FLOW', 'SUM', 'COUNT', '{DAY}', 'AUTHORIZED',
 '{read_insights}', NULL, FALSE, 55, 'Sum of the per-type reaction counts returned by Meta.'),
(1, 'facebook.post.comments', 'comments.summary.total_count', 'META_GRAPH', 'Post comments',
 'Number of comments on the post.', 'ENGAGEMENT', 'CONTENT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{pages_read_engagement}', NULL, FALSE, 240, 'Only the count is read, never the comments themselves.'),
(1, 'facebook.post.shares', 'shares.count', 'META_GRAPH', 'Post shares',
 'Number of times the post was shared.', 'ENGAGEMENT', 'CONTENT', 'GAUGE', 'LAST', 'COUNT', '{INSTANT}', 'AUTHORIZED',
 '{pages_read_engagement}', NULL, FALSE, 250, NULL);
--rollback DELETE FROM metric_definitions WHERE platform_id = 1 AND code IN ('facebook.reactions', 'facebook.post.comments', 'facebook.post.shares');
