package com.dashboard.platform.integration.youtube.service.impl;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.QualityFlag;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.AccountProfile;
import com.dashboard.platform.integration.spi.AudienceReport;
import com.dashboard.platform.integration.spi.AvailabilityCheck;
import com.dashboard.platform.integration.spi.AuthorizationCallback;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import com.dashboard.platform.integration.spi.CollectionRequest;
import com.dashboard.platform.integration.spi.CollectionResult;
import com.dashboard.platform.integration.spi.ContentAttributes;
import com.dashboard.platform.integration.spi.ContentMetricsUpdate;
import com.dashboard.platform.integration.spi.ContentObservation;
import com.dashboard.platform.integration.spi.DataCategory;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.MetricCapability;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.PlatformUnavailableException;
import com.dashboard.platform.integration.spi.PurgeRule;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.StatisticsResult;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import com.dashboard.platform.integration.support.google.GoogleOAuthClient;
import com.dashboard.platform.integration.support.google.GoogleOAuthSettings;
import com.dashboard.platform.integration.youtube.client.YouTubeApiClient;
import com.dashboard.platform.integration.youtube.config.YouTubeProperties;
import com.dashboard.platform.integration.youtube.dto.YouTubeAnalyticsReport;
import com.dashboard.platform.integration.youtube.dto.YouTubeChannelListResponse;
import com.dashboard.platform.integration.youtube.dto.YouTubePlaylistItemListResponse;
import com.dashboard.platform.integration.youtube.dto.YouTubeReportList;
import com.dashboard.platform.integration.youtube.dto.YouTubeReportingJobList;
import com.dashboard.platform.integration.youtube.dto.YouTubeVideoListResponse;
import com.dashboard.platform.integration.youtube.service.YouTubeIntegrationService;
import com.dashboard.platform.integration.youtube.support.YouTubeReachReportParser;
import java.math.BigDecimal;
import java.math.MathContext;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;

@Slf4j
@Service
public class YouTubeIntegrationServiceImpl implements YouTubeIntegrationService {

    static final String SCOPE_YOUTUBE = "https://www.googleapis.com/auth/youtube.readonly";
    static final String SCOPE_ANALYTICS = "https://www.googleapis.com/auth/yt-analytics.readonly";
    /** YouTube reports daily values and resets quota on Pacific Time. */
    static final ZoneId REPORTING_ZONE = ZoneId.of("America/Los_Angeles");
    /** Earliest start date the YouTube Analytics API accepts; lifetime per-video values are queried from here. */
    static final LocalDate YOUTUBE_EPOCH = LocalDate.of(2005, 2, 14);

    /** Analytics API metric → catalogue code (all owner-authorized, daily). */
    static final Map<String, String> ANALYTICS_METRICS = orderedMap(
            "views", "youtube.views",
            "engagedViews", "youtube.engaged_views",
            "estimatedMinutesWatched", "youtube.watch_time",
            "averageViewDuration", "youtube.average_view_duration",
            "averageViewPercentage", "youtube.average_view_percentage",
            "subscribersGained", "youtube.subscribers_gained",
            "subscribersLost", "youtube.subscribers_lost",
            "likes", "youtube.likes",
            "dislikes", "youtube.dislikes",
            "comments", "youtube.comments",
            "shares", "youtube.shares",
            "videosAddedToPlaylists", "youtube.videos_added_to_playlists",
            "videosRemovedFromPlaylists", "youtube.videos_removed_from_playlists");
    /**
     * The daily channel metrics in small groups, one request each. YouTube returns a range only "up until the last day
     * for which all requested metrics are fully processed", so one slow metric would hold back the others if they
     * were asked for together; this way each group arrives as soon as YouTube has processed it.
     */
    static final List<Map<String, String>> ANALYTICS_METRIC_GROUPS = List.of(
            subMap("views", "estimatedMinutesWatched", "averageViewDuration", "averageViewPercentage"),
            subMap("subscribersGained", "subscribersLost"),
            subMap("likes", "dislikes", "comments", "shares"),
            subMap("videosAddedToPlaylists", "videosRemovedFromPlaylists"),
            subMap("engagedViews"));

    /** Every daily channel metric in a request of its own, for the newest days (see {@link #RECENT_DAYS}). */
    static final List<Map<String, String>> SINGLE_METRICS = ANALYTICS_METRIC_GROUPS.stream()
            .flatMap(group -> group.keySet().stream()).map(YouTubeIntegrationServiceImpl::subMap).toList();

    /**
     * Requests whose range reaches into the last this many days of a run ask for each metric separately: one slow
     * metric would otherwise end the whole response early (14 requests instead of 5 for an incremental run).
     */
    static final int RECENT_DAYS = 14;

    private static Map<String, String> subMap(String... apiNames) {
        Map<String, String> group = new LinkedHashMap<>();
        for (String apiName : apiNames) {
            group.put(apiName, java.util.Objects.requireNonNull(ANALYTICS_METRICS.get(apiName), apiName));
        }
        return java.util.Collections.unmodifiableMap(group);
    }

    /** API metrics written as percentages (23.48); the catalogue stores fractions (0.2348). */
    static final Set<String> PERCENT_METRICS = Set.of("averageViewPercentage");
    /** Per-video daily values (dimensions day,video): API metric → catalogue code. */
    static final Map<String, String> VIDEO_DAILY_METRICS = orderedMap(
            "views", "youtube.video.period_views",
            "estimatedMinutesWatched", "youtube.video.period_watch_time",
            "subscribersGained", "youtube.video.period_subscribers_gained",
            "subscribersLost", "youtube.video.period_subscribers_lost",
            "likes", "youtube.video.period_likes",
            "comments", "youtube.video.period_comments",
            "shares", "youtube.video.period_shares");
    /** The per-video daily values read before the engagement columns were added; used if YouTube refuses those. */
    static final Map<String, String> VIDEO_DAILY_BASE_METRICS = orderedMap(
            "views", "youtube.video.period_views",
            "estimatedMinutesWatched", "youtube.video.period_watch_time",
            "subscribersGained", "youtube.video.period_subscribers_gained");
    /** Card metrics per day (their own request: they may be processed later than the other daily values). */
    static final Map<String, String> CARD_METRICS = orderedMap(
            "cardImpressions", "youtube.card_impressions",
            "cardClicks", "youtube.card_clicks",
            "cardTeaserImpressions", "youtube.card_teaser_impressions",
            "cardTeaserClicks", "youtube.card_teaser_clicks");
    /** Per-video lifetime values (dimension video, since the video was published): API metric → catalogue code. */
    static final Map<String, String> VIDEO_LIFETIME_METRICS = orderedMap(
            "estimatedMinutesWatched", "youtube.video.lifetime_watch_time",
            "averageViewDuration", "youtube.video.average_view_duration",
            "averageViewPercentage", "youtube.video.average_view_percentage");
    static final List<String> PUBLIC_METRICS = List.of("youtube.channel.subscribers", "youtube.channel.total_views",
            "youtube.channel.video_count");
    private static final String TRAFFIC_CODE = "youtube.views_by_traffic_source";
    private static final String TRAFFIC_WATCH_TIME_CODE = "youtube.watch_time_by_traffic_source";
    static final String IMPRESSIONS_CODE = "youtube.impressions";
    static final String LIFETIME_VIEWS_CODE = "youtube.lifetime_views";
    static final String VIDEO_IMPRESSIONS_CODE = "youtube.video.period_impressions";
    static final String VIDEO_CTR_CODE = "youtube.video.impressions_ctr";

    /** YouTube Reporting API report with daily thumbnail impressions and click-through rate per video. */
    static final String REACH_REPORT_TYPE = "channel_reach_basic_a1";
    static final String REACH_JOB_NAME = "Platform Data Dashboard reach";
    static final String STATE_REACH_JOB = "youtube.reach.jobId";
    static final String STATE_REACH_CREATED_AFTER = "youtube.reach.createdAfter";
    /** When YouTube created the reach report job (its first files are expected about two days later). */
    static final String STATE_REACH_JOB_CREATED = "youtube.reach.jobCreatedAt";
    /** "true" when the sign-in manages but does not own the channel: the Reporting API has no impressions for it. */
    static final String STATE_REACH_NOT_OWNER = "youtube.reach.notOwner";
    static final int REACH_FIRST_REPORT_DAYS = 2;
    private static final DateTimeFormatter REQUESTED_DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);
    /** The channel's creation day (Pacific Time), from the last statistics read. */
    static final String STATE_CHANNEL_CREATED = "youtube.channel.createdOn";
    /** The channel's uploads playlist ({@code UU…}), from the last statistics read. */
    static final String STATE_UPLOADS = "youtube.channel.uploadsPlaylist";
    /** Content-statistics cursors: read the video lists first, continue a list, refresh the stored videos. */
    static final String LISTS_CURSOR = "lists";
    static final String KNOWN_CURSOR = "known";
    /** Content-analytics cursor: per-video analytics continue at this position of the stored videos. */
    static final String VIDEOS_CURSOR = "videos|";
    /** Data categories: requests or reports with their own availability (decision #42). */
    static final String CATEGORY_CHANNEL_DAILY = "channel_daily";
    static final String CATEGORY_TRAFFIC = "traffic";
    static final String CATEGORY_CARDS = "cards";
    static final String CATEGORY_VIDEO_DAILY = "video_daily";
    static final String CATEGORY_IMPRESSIONS = "impressions";
    /** Ids per videos.list request (YouTube's maximum). */
    static final int VIDEOS_PER_REQUEST = 50;
    /** Content-phase cursor for the final step that reads the reach reports (after every video is stored). */
    static final String REACH_CURSOR = "reach";
    /** Report files downloaded per collector call; the rest continue through the cursor. */
    static final int REACH_REPORTS_PER_CALL = 15;
    /**
     * Marks a channel the sign-in manages but does not own (YouTube Studio channel permissions): YouTube Analytics
     * answers for it, the Reporting API (impressions) only for the sign-in's own channel.
     */
    static final String MANAGER_PERMISSION = "channel-manager";
    /** Most candidate channels checked for manager access in one discovery. */
    static final int MAX_MANAGED_CANDIDATES = 25;
    /**
     * 2: channel history since creation, per-video analytics, impressions. 3: per-video likes, comments, shares and
     * subscribers lost, watch time by traffic source and card metrics. Accounts imported with an older version are
     * imported once more.
     */
    static final int BACKFILL_VERSION = 3;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final YouTubeProperties properties;
    private final YouTubeApiClient api;
    private final GoogleOAuthClient oauth;
    private final Clock clock;

    public YouTubeIntegrationServiceImpl(YouTubeProperties properties, YouTubeApiClient api,
            PlatformRestClientFactory factory, Clock clock) {
        this.properties = properties;
        this.api = api;
        this.clock = clock;
        this.oauth = new GoogleOAuthClient(new GoogleOAuthSettings(properties.clientId(), properties.clientSecret(),
                properties.authorizeUrl(), properties.tokenUrl(), properties.revokeUrl(), properties.userinfoUrl()),
                factory, clock);
    }

    @Override
    public PlatformCode platform() {
        return PlatformCode.YOUTUBE;
    }

    @Override
    public boolean isConfigured() {
        return oauth.isConfigured();
    }

    // ---- OAuth -------------------------------------------------------------------------------------------------

    @Override
    public URI authorizationUrl(AuthorizationRequest request) {
        return oauth.authorizationUrl(request);
    }

    /**
     * YouTube issues one channel per sign-in (each Brand Account channel is its own Google identity), so the
     * connection is named after that channel; Brand Account sign-ins otherwise only show a generated e-mail address.
     */
    @Override
    public TokenSet exchangeCode(AuthorizationCallback callback) {
        TokenSet tokens = oauth.exchangeCode(callback);
        try {
            YouTubeChannelListResponse mine = api.myChannels(tokens.accessToken());
            if (mine.items() != null && mine.items().size() == 1 && mine.items().getFirst().snippet() != null
                    && mine.items().getFirst().snippet().title() != null) {
                return tokens.withIdentity(tokens.externalUserId(), mine.items().getFirst().snippet().title());
            }
        } catch (RuntimeException e) {
            log.debug("Channel name lookup after YouTube sign-in failed: {}", e.getClass().getSimpleName());
        }
        return tokens;
    }

    @Override
    public Optional<TokenSet> refresh(TokenSet current) {
        return Optional.of(oauth.refresh(current));
    }

    @Override
    public void revoke(TokenSet tokens) {
        oauth.revoke(tokens);
    }

    @Override
    public boolean supportsPkce() {
        return true;
    }

    @Override
    public Set<String> requestedScopes() {
        return Set.of(SCOPE_YOUTUBE, SCOPE_ANALYTICS);
    }

    @Override
    public Set<String> requiredScopes() {
        return Set.of(SCOPE_YOUTUBE, SCOPE_ANALYTICS);
    }

    // ---- Discovery ---------------------------------------------------------------------------------------------

    @Override
    public List<DiscoveredAccount> discover(TokenSet connectionTokens) {
        YouTubeChannelListResponse response = api.myChannels(connectionTokens.accessToken());
        if (response.items() == null) {
            return List.of();
        }
        Set<String> permissions = permissions(connectionTokens);
        return response.items().stream().map(c -> discovered(c, permissions)).toList();
    }

    /**
     * The sign-in's own channel plus the candidates it manages. Google lists only owned channels
     * ({@code channels.list?mine=true}), but YouTube Analytics also answers for channels the Google account was given
     * access to in YouTube Studio; a candidate counts as managed when such a query succeeds.
     */
    @Override
    public List<DiscoveredAccount> discover(TokenSet connectionTokens, Set<String> candidateIds) {
        List<DiscoveredAccount> result = new ArrayList<>(discover(connectionTokens));
        if (candidateIds == null || candidateIds.isEmpty() || !connectionTokens.grantedScopes().contains(SCOPE_ANALYTICS)) {
            return result;
        }
        Set<String> known = new java.util.HashSet<>();
        result.forEach(a -> known.add(a.externalAccountId()));
        Set<String> permissions = new LinkedHashSet<>(permissions(connectionTokens));
        permissions.add(MANAGER_PERMISSION);
        LocalDate yesterday = LocalDate.now(clock.withZone(REPORTING_ZONE)).minusDays(1);
        candidateIds.stream().filter(id -> id != null && !id.isBlank() && !known.contains(id)).distinct()
                .limit(MAX_MANAGED_CANDIDATES).forEach(id -> {
                    try {
                        api.query(id, yesterday.minusDays(27), yesterday, "views", null, null, null, null,
                                connectionTokens.accessToken());
                        YouTubeChannelListResponse channel = api.channelsById(id, connectionTokens.accessToken());
                        if (channel.items() != null && !channel.items().isEmpty()) {
                            result.add(discovered(channel.items().getFirst(), permissions));
                        }
                    } catch (InsufficientPermissionException | PlatformContractException e) {
                        log.debug("YouTube channel {} is not managed by this sign-in", id);
                    } catch (PlatformUnavailableException e) {
                        log.debug("Manager access to YouTube channel {} could not be checked: {}", id, e.getMessage());
                    }
                });
        return result;
    }

    private static Set<String> permissions(TokenSet tokens) {
        Set<String> permissions = new LinkedHashSet<>();
        if (tokens.grantedScopes().contains(SCOPE_YOUTUBE)) {
            permissions.add("youtube.readonly");
        }
        if (tokens.grantedScopes().contains(SCOPE_ANALYTICS)) {
            permissions.add("yt-analytics.readonly");
        }
        return permissions;
    }

    private static DiscoveredAccount discovered(YouTubeChannelListResponse.Channel c, Set<String> permissions) {
        return new DiscoveredAccount(c.id(), AccountType.YOUTUBE_CHANNEL,
                c.snippet() == null ? c.id() : c.snippet().title(),
                c.snippet() == null ? null : c.snippet().customUrl(),
                c.snippet() == null || c.snippet().thumbnails() == null ? null : c.snippet().thumbnails().bestUrl(),
                null, REPORTING_ZONE.getId(), null, permissions, true, null, channelStatistics(c));
    }

    /** Channel counts exactly as channels.list reports them; a hidden subscriber count is left out. */
    static List<DiscoveredAccount.Statistic> channelStatistics(YouTubeChannelListResponse.Channel channel) {
        YouTubeChannelListResponse.Statistics s = channel.statistics();
        if (s == null) {
            return List.of();
        }
        List<DiscoveredAccount.Statistic> result = new ArrayList<>();
        if (!Boolean.TRUE.equals(s.hiddenSubscriberCount())) {
            addCount(result, "subscribers", "Subscribers", s.subscriberCount());
        }
        addCount(result, "views", "Views", s.viewCount());
        addCount(result, "videos", "Videos", s.videoCount());
        return result;
    }

    private static void addCount(List<DiscoveredAccount.Statistic> target, String code, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        try {
            target.add(new DiscoveredAccount.Statistic(code, label, Long.parseLong(value.trim())));
        } catch (NumberFormatException e) {
            log.debug("Ignoring non-numeric YouTube {} count", code);
        }
    }

    // ---- Collection --------------------------------------------------------------------------------------------

    @Override
    public List<MetricCapability> capabilities(AccountContext account) {
        boolean analytics = analyticsAuthorized(account);
        List<MetricCapability> result = new ArrayList<>();
        PUBLIC_METRICS.forEach(code -> result.add(new MetricCapability(code, true, null)));
        String reason = account.accessMode() == AccessMode.PUBLIC
                ? "Requires the channel owner's authorization (YouTube Analytics API)."
                : "The yt-analytics.readonly permission was not granted.";
        ANALYTICS_METRICS.values().forEach(code -> result.add(new MetricCapability(code, analytics, analytics ? null : reason)));
        result.add(new MetricCapability(TRAFFIC_CODE, analytics, analytics ? null : reason));
        result.add(new MetricCapability(TRAFFIC_WATCH_TIME_CODE, analytics, analytics ? null : reason));
        CARD_METRICS.values().forEach(code -> result.add(new MetricCapability(code, analytics, analytics ? null : reason)));
        result.add(new MetricCapability(IMPRESSIONS_CODE, analytics, analytics ? null : reason));
        result.add(new MetricCapability(LIFETIME_VIEWS_CODE, analytics, analytics ? null : reason));
        return result;
    }

    /**
     * Impressions come from daily Reporting API files: they need the channel owner's sign-in, and the first files
     * arrive about two days after the report job is created. Until the first file is read the metric is awaiting its
     * first report (a week after the expected day it is treated as available, so a missing report shows as no data).
     */
    @Override
    public List<MetricCapability> capabilities(AccountContext account, Map<String, String> state) {
        List<MetricCapability> result = new ArrayList<>(capabilities(account));
        if (!analyticsAuthorized(account)) {
            return result;
        }
        MetricCapability impressions;
        if ("true".equals(state.get(STATE_REACH_NOT_OWNER))) {
            impressions = MetricCapability.permissionRequired(IMPRESSIONS_CODE, "Impressions come from the YouTube "
                    + "Reporting API, which serves only the channel's owner. This sign-in manages the channel; sign in "
                    + "with the Google account that owns it to add impressions.");
        } else if (blankToNull(state.get(STATE_REACH_CREATED_AFTER)) == null) {
            Instant created = instant(state.get(STATE_REACH_JOB_CREATED));
            LocalDate expected = created == null ? null
                    : created.atZone(REPORTING_ZONE).toLocalDate().plusDays(REACH_FIRST_REPORT_DAYS);
            LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
            if (expected != null && today.isAfter(expected.plusDays(7))) {
                return result;
            }
            String requested = created == null ? "" : " (requested "
                    + created.atZone(REPORTING_ZONE).toLocalDate().format(REQUESTED_DAY) + ")";
            // Google: the first report is available within 48 hours of the job's creation.
            Instant expectedAt = created == null ? null : created.plus(Duration.ofHours(48));
            impressions = MetricCapability.awaitingFirstReport(IMPRESSIONS_CODE, "YouTube delivers impressions as daily "
                    + "report files. The first files arrive within 48 hours after the dashboard asks for them" + requested
                    + " and include up to 30 days before that.", expected, expectedAt);
        } else {
            return result;
        }
        result.replaceAll(c -> c.metricCode().equals(IMPRESSIONS_CODE) ? impressions : c);
        return result;
    }

    /** Google: a report job's first file is available within 48 hours of its creation; until it has been read. */
    @Override
    public Optional<Instant> firstReportExpectedAt(Map<String, String> state) {
        if ("true".equals(state.get(STATE_REACH_NOT_OWNER)) || blankToNull(state.get(STATE_REACH_CREATED_AFTER)) != null) {
            return Optional.empty();
        }
        Instant created = instant(state.get(STATE_REACH_JOB_CREATED));
        return created == null ? Optional.empty() : Optional.of(created.plus(Duration.ofHours(48)));
    }

    /** Current statistics come from the YouTube Data API (one cheap request) on their own schedule. */
    @Override
    public boolean supportsStatisticsSync() {
        return true;
    }

    /**
     * Daily channel analytics (one Analytics request; YouTube returns a range only up to the last day for which every
     * requested metric is processed, so these share their availability), traffic sources, cards, per-video analytics
     * and impressions (Reporting API files). The first category drives how often daily analytics are checked.
     */
    @Override
    public List<DataCategory> dataCategories() {
        return List.of(
                new DataCategory(CATEGORY_CHANNEL_DAILY, "Daily channel analytics", false,
                        Set.copyOf(ANALYTICS_METRICS.values())),
                new DataCategory(CATEGORY_TRAFFIC, "Traffic sources", false, Set.of(TRAFFIC_CODE, TRAFFIC_WATCH_TIME_CODE)),
                new DataCategory(CATEGORY_CARDS, "Cards", false, Set.copyOf(CARD_METRICS.values())),
                new DataCategory(CATEGORY_VIDEO_DAILY, "Per-video analytics", true, Set.copyOf(VIDEO_DAILY_METRICS.values())),
                new DataCategory(CATEGORY_IMPRESSIONS, "Impressions (Reporting API)", false, Set.of(IMPRESSIONS_CODE)));
    }

    /** Video statistics and details come from the Data API on their own schedule; analytics read the stored videos. */
    @Override
    public boolean supportsContentStatisticsSync() {
        return true;
    }

    /**
     * Subscribers, lifetime views of public videos and the public video count, with the channel's current title,
     * handle and avatar: one {@code channels.list} request (1 quota unit). The creation day is remembered so the
     * analytics never ask for days before the channel existed.
     */
    @Override
    public StatisticsResult collectStatistics(AccountContext account) {
        YouTubeChannelListResponse.Channel channel = channel(account.externalAccountId(), token(account));
        List<String> warnings = new ArrayList<>();
        List<MetricObservation> observations = snapshot(channel, account.accessMode(), warnings);
        YouTubeChannelListResponse.Snippet snippet = channel.snippet();
        LocalDate created = channelCreated(channel);
        AccountProfile profile = snippet == null ? null : new AccountProfile(snippet.title(), snippet.customUrl(),
                snippet.thumbnails() == null ? null : snippet.thumbnails().bestUrl(), snippet.description(),
                snippet.country(), created);
        Map<String, String> state = new HashMap<>();
        if (created != null) {
            state.put(STATE_CHANNEL_CREATED, created.toString());
        }
        String uploads = uploadsPlaylist(channel);
        if (uploads != null) {
            state.put(STATE_UPLOADS, uploads);
        }
        return new StatisticsResult(observations, profile, 1, 1, warnings, state);
    }

    /**
     * Daily YouTube Analytics values for the range (signed-in channels only), plus lifetime views of all videos. The
     * Data API counts are read by {@link #collectStatistics}. YouTube returns rows only for days it has published, so
     * days it has not published yet are simply absent and are asked for again by later runs.
     */
    @Override
    public CollectionResult collectAccountMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        if (account.accessMode() != AccessMode.AUTHORIZED) {
            return CollectionResult.empty();
        }
        SecretValue token = token(account);
        List<MetricObservation> observations = new ArrayList<>();
        Map<String, String> state = new HashMap<>();
        int calls = 0;

        LocalDate chunkStart = request.cursor() != null ? LocalDate.parse(request.cursor()) : request.from();
        if (request.cursor() == null) {
            LocalDate created = createdOn(request.state());
            if (created == null) {
                created = channelCreated(channel(account.externalAccountId(), token));
                calls++;
                if (created != null) {
                    state.put(STATE_CHANNEL_CREATED, created.toString());
                }
            }
            // Days before the channel existed have no data: start the history at its creation day.
            if (created != null && created.isAfter(chunkStart)) {
                chunkStart = created;
            }
            if (analyticsAuthorized(account)) {
                calls++;
                lifetimeViews(account.externalAccountId(), created, request.to(), token).ifPresent(observations::add);
            }
        }
        int pages = 0;
        List<AvailabilityCheck> checks = new ArrayList<>();
        while (!chunkStart.isAfter(request.to()) && pages < Math.max(1, request.pageBudget())) {
            LocalDate chunkEnd = chunkStart.plusDays(properties.analyticsChunkDays() - 1L);
            if (chunkEnd.isAfter(request.to())) {
                chunkEnd = request.to();
            }
            // A response ends at the last day for which ALL its metrics are released, so for the newest days each metric
            // is asked for on its own and gets exactly YouTube's newest day (decision #67); older ranges use the groups.
            boolean recent = !chunkEnd.isBefore(request.to().minusDays(RECENT_DAYS - 1L));
            for (Map<String, String> group : recent ? SINGLE_METRICS : ANALYTICS_METRIC_GROUPS) {
                YouTubeAnalyticsReport daily = api.report(account.externalAccountId(), chunkStart, chunkEnd,
                        String.join(",", group.keySet()), "day", token);
                observations.addAll(parseDaily(daily, group));
                calls++;
            }
            observations.addAll(parseTraffic(trafficReport(account.externalAccountId(), chunkStart, chunkEnd, token)));
            calls++;
            Optional<YouTubeAnalyticsReport> cards = cardReport(account.externalAccountId(), chunkStart, chunkEnd, token);
            calls++;
            cards.ifPresent(report -> observations.addAll(parseDaily(report, CARD_METRICS)));
            checks.add(AvailabilityCheck.ok(CATEGORY_CHANNEL_DAILY, chunkStart, chunkEnd));
            checks.add(AvailabilityCheck.ok(CATEGORY_TRAFFIC, chunkStart, chunkEnd));
            checks.add(cards.isPresent() ? AvailabilityCheck.ok(CATEGORY_CARDS, chunkStart, chunkEnd)
                    : AvailabilityCheck.failed(CATEGORY_CARDS, chunkStart, chunkEnd, "YouTube did not return card metrics."));
            chunkStart = chunkEnd.plusDays(1);
            pages++;
        }
        String nextCursor = chunkStart.isAfter(request.to()) ? null : chunkStart.toString();
        return new CollectionResult(observations, List.of(), nextCursor, calls, calls, List.of(), List.of(), state,
                List.of(), checks);
    }

    private static LocalDate createdOn(Map<String, String> state) {
        String value = state.get(STATE_CHANNEL_CREATED);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * Current statistics and details of the channel's videos from the YouTube Data API only (no Analytics request):
     * views, likes, comments, title, description, thumbnail, duration, privacy status and live-stream times.
     *
     * <p>With {@link CollectionRequest#readContentLists()} the channel's lists are read first, in
     * {@link #videoPlaylists order}: long videos ({@code UULF…}), Shorts ({@code UUSH…}) and live streams
     * ({@code UULV…}), which give each public video its type, then the uploads playlist ({@code UU…}) for private and
     * unlisted videos. The uploads playlist alone is not complete: for a real channel it listed 4,088 entries but only
     * 3,716 distinct videos, while the three type lists held exactly YouTube's 4,064 public videos. Then every stored
     * video not read yet in this run is asked for with {@code videos.list} (50 per request); a stored video YouTube no
     * longer returns was deleted or is no longer visible with this access, and is reported as removed.
     */
    @Override
    public CollectionResult collectContentStatistics(CollectionRequest request) {
        String cursor = request.cursor();
        if (cursor == null) {
            cursor = request.readContentLists() ? LISTS_CURSOR : KNOWN_CURSOR;
        }
        if (cursor.equals(LISTS_CURSOR) || cursor.startsWith(LISTS_CURSOR + "|")) {
            return readVideoLists(request, cursor);
        }
        return refreshKnownVideos(request);
    }

    /** One page budget of the channel's video lists; ends with the cursor that refreshes the stored videos. */
    private CollectionResult readVideoLists(CollectionRequest request, String cursor) {
        AccountContext account = request.account();
        SecretValue token = token(account);
        int calls = 0;
        String uploads;
        int list;
        int processed;
        String pageToken;
        if (cursor.equals(LISTS_CURSOR)) {
            uploads = request.state().get(STATE_UPLOADS);
            if (uploads == null) {
                uploads = uploadsPlaylist(channel(account.externalAccountId(), token));
                calls++;
            }
            if (uploads == null) {
                return new CollectionResult(List.of(), List.of(), KNOWN_CURSOR, calls, calls, List.of());
            }
            list = 0;
            processed = 0;
            pageToken = null;
        } else {
            // lists|uploads|processed|pageToken|list
            String[] parts = cursor.split("\\|", -1);
            uploads = parts[1];
            processed = Integer.parseInt(parts[2]);
            pageToken = parts[3].isEmpty() ? null : parts[3];
            list = Integer.parseInt(parts[4]);
        }
        List<String> lists = videoPlaylists(uploads);
        LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
        List<ContentObservation> content = new ArrayList<>();
        Set<String> requested = new HashSet<>();
        int pages = 0;
        boolean finished = false;
        while (pages < Math.max(1, request.pageBudget()) && processed < properties.maxVideos()) {
            String playlistId = lists.get(list);
            YouTubePlaylistItemListResponse page;
            try {
                page = api.playlistItems(playlistId, pageToken, token);
            } catch (PlatformContractException e) {
                if (!isNotFound(e) || pageToken != null) {
                    throw e;
                }
                // YouTube answers 404 (playlistNotFound) for a list the channel does not have (no Shorts, no live
                // streams, no public videos at all): an empty list, not a failure.
                log.debug("YouTube playlist {} not available for {}: {}", playlistId, account.externalAccountId(),
                        e.getPlatformErrorCode());
                page = null;
            } finally {
                calls++;
                pages++;
            }
            List<String> ids = page == null || page.items() == null ? List.of() : page.items().stream()
                    .filter(i -> i.contentDetails() != null && i.contentDetails().videoId() != null)
                    .map(i -> i.contentDetails().videoId())
                    .filter(id -> !request.collectedContentIds().contains(id) && requested.add(id))
                    .limit(properties.maxVideos() - (long) processed).toList();
            if (!ids.isEmpty()) {
                YouTubeVideoListResponse videos = api.videos(ids, token);
                calls++;
                ContentType type = listType(lists, list);
                Set<String> asked = Set.copyOf(ids);
                if (videos.items() != null) {
                    videos.items().stream().filter(v -> asked.contains(v.id()))
                            .forEach(v -> content.add(videoObservation(v, type, today, account.accessMode())));
                }
                processed += ids.size();
            }
            pageToken = page == null ? null : page.nextPageToken();
            if (pageToken == null) {
                if (list + 1 >= lists.size()) {
                    finished = true;
                    break;
                }
                list++;
            }
        }
        boolean more = !finished && processed < properties.maxVideos();
        String next = more ? LISTS_CURSOR + "|" + uploads + "|" + processed + "|" + (pageToken == null ? "" : pageToken)
                + "|" + list : KNOWN_CURSOR;
        return new CollectionResult(List.of(), content, next, calls, calls, List.of());
    }

    /**
     * Refreshes stored videos this run has not read yet, {@code pageBudget} requests of 50 at a time. A video YouTube
     * does not return is reported as removed, unless a request returned none of its videos at all (an API problem is
     * more likely than every one of them being deleted at once).
     */
    private CollectionResult refreshKnownVideos(CollectionRequest request) {
        AccountContext account = request.account();
        List<String> remaining = request.knownContentIds().stream()
                .filter(id -> !request.collectedContentIds().contains(id)).toList();
        if (remaining.isEmpty()) {
            return CollectionResult.empty();
        }
        SecretValue token = token(account);
        LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
        List<String> batch = remaining.subList(0, Math.min(remaining.size(),
                Math.max(1, request.pageBudget()) * VIDEOS_PER_REQUEST));
        List<ContentObservation> content = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int calls = 0;
        for (int start = 0; start < batch.size(); start += VIDEOS_PER_REQUEST) {
            List<String> ids = batch.subList(start, Math.min(start + VIDEOS_PER_REQUEST, batch.size()));
            YouTubeVideoListResponse videos = api.videos(ids, token);
            calls++;
            Set<String> returned = new HashSet<>();
            if (videos.items() != null) {
                for (YouTubeVideoListResponse.Video video : videos.items()) {
                    if (!ids.contains(video.id()) || !returned.add(video.id())) {
                        continue;
                    }
                    content.add(videoObservation(video, null, today, account.accessMode()));
                }
            }
            if (returned.isEmpty() && ids.size() > 1) {
                warnings.add("YouTube returned none of " + ids.size() + " stored videos; they are kept and asked for again"
                        + " by the next refresh.");
                continue;
            }
            ids.stream().filter(id -> !returned.contains(id)).forEach(removed::add);
        }
        // Skipped videos (a request that returned nothing) are not stored, so they would be asked for again: stop
        // after this call when that happened, instead of repeating the same request.
        boolean more = remaining.size() > batch.size() && warnings.isEmpty();
        return new CollectionResult(List.of(), content, more ? KNOWN_CURSOR : null, calls, calls, warnings, List.of(),
                Map.of(), removed);
    }

    /** The type a video gets from the list it was found in: long videos, Shorts, live streams; unknown for uploads. */
    static ContentType listType(List<String> lists, int index) {
        if (lists.size() < 4) {
            return null;
        }
        return switch (index) {
            case 0 -> ContentType.VIDEO;
            case 1 -> ContentType.SHORT;
            case 2 -> ContentType.LIVE;
            default -> null;
        };
    }

    /** A video with its current counts and details; a type from the channel's type lists is confirmed. */
    private static ContentObservation videoObservation(YouTubeVideoListResponse.Video video, ContentType type,
            LocalDate today, AccessMode basis) {
        YouTubeVideoListResponse.Snippet snippet = video.snippet();
        YouTubeVideoListResponse.LiveStreamingDetails live = video.liveStreamingDetails();
        ContentAttributes attributes = new ContentAttributes(
                snippet == null ? null : snippet.description(),
                video.contentDetails() == null ? null : durationSeconds(video.contentDetails().duration()),
                video.status() == null ? null : blankToNull(video.status().privacyStatus()),
                live == null ? null : instant(live.scheduledStartTime()),
                live == null ? null : instant(live.actualStartTime()),
                live == null ? null : instant(live.actualEndTime()),
                type != null);
        return new ContentObservation(video.id(), type, snippet == null ? null : snippet.title(),
                "https://www.youtube.com/watch?v=" + video.id(),
                snippet == null || snippet.thumbnails() == null ? null : snippet.thumbnails().bestUrl(),
                snippet == null ? null : instant(snippet.publishedAt()), publicMetrics(video, today, basis), attributes);
    }

    /** ISO 8601 duration in seconds; null when absent, unreadable or zero (a live stream that has not started). */
    static Integer durationSeconds(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            long seconds = Duration.parse(iso).getSeconds();
            return seconds <= 0 || seconds > Integer.MAX_VALUE ? null : (int) seconds;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String uploadsPlaylist(YouTubeChannelListResponse.Channel channel) {
        return channel == null || channel.contentDetails() == null || channel.contentDetails().relatedPlaylists() == null
                ? null : blankToNull(channel.contentDetails().relatedPlaylists().uploads());
    }

    /**
     * YouTube Analytics values for the stored videos (signed-in channels only), {@code pageBudget × 50} videos per
     * call: lifetime watch time, average view duration and percentage viewed, the Shorts/video/live type with the most
     * views, and daily views, watch time and subscribers. A final step reads the daily impressions reports. The video
     * list and the public counts come from {@link #collectContentStatistics}, so an Analytics failure never stops them.
     */
    @Override
    public CollectionResult collectContentMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        if (!analyticsAuthorized(account)) {
            return CollectionResult.empty();
        }
        SecretValue token = token(account);
        if (REACH_CURSOR.equals(request.cursor())) {
            return CollectionResult.empty(); // runs paused before report files had their own phase: read there now
        }
        // Cursors of runs paused before the video lists moved to the statistics track start again from the first video.
        int offset = 0;
        if (request.cursor() != null && request.cursor().startsWith(VIDEOS_CURSOR)) {
            try {
                offset = Integer.parseInt(request.cursor().substring(VIDEOS_CURSOR.length()));
            } catch (NumberFormatException e) {
                offset = 0;
            }
        }
        List<String> known = request.knownContentIds();
        int from = Math.min(offset, known.size());
        // One batch per call (each video's daily values for two years are a large answer), so every call stores soon.
        int to = Math.min(known.size(), from + properties.videoBatchSize());
        LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
        Map<String, VideoValues> values = new LinkedHashMap<>();
        known.subList(from, to).forEach(id -> values.put(id, new VideoValues()));
        List<String> warnings = new ArrayList<>();
        int calls = values.isEmpty() ? 0 : addVideoAnalytics(account, request, token, values, today, warnings);
        List<ContentMetricsUpdate> updates = values.entrySet().stream()
                .filter(e -> !e.getValue().metrics.isEmpty() || e.getValue().type != null)
                .map(e -> new ContentMetricsUpdate(e.getKey(), e.getValue().metrics, e.getValue().type))
                .toList();
        List<AvailabilityCheck> checks = new ArrayList<>();
        if (!values.isEmpty()) {
            LocalDate dailyFrom = videoDailyFrom(request);
            checks.add(warnings.isEmpty() ? AvailabilityCheck.ok(CATEGORY_VIDEO_DAILY, dailyFrom, request.to())
                    : AvailabilityCheck.failed(CATEGORY_VIDEO_DAILY, dailyFrom, request.to(), warnings.getFirst()));
        }
        String next = to < known.size() ? VIDEOS_CURSOR + to : null;
        return new CollectionResult(List.of(), List.of(), next, calls, calls, warnings, updates, Map.of(), List.of(),
                checks);
    }

    /** Impressions and click-through rates come as daily Reporting API files, looked for on every analytics run. */
    @Override
    public boolean supportsReportFiles() {
        return true;
    }

    /**
     * The impressions report files YouTube produced since the last run (signed-in channels only): one listing request,
     * plus one download per new file. YouTube posts the first files about two days after the report job was created.
     */
    @Override
    public CollectionResult collectReportFiles(CollectionRequest request) {
        if (!analyticsAuthorized(request.account())) {
            return CollectionResult.empty();
        }
        return collectReach(request, token(request.account()));
    }

    /**
     * The lists a channel's videos are read from: long videos ({@code UULF…}), Shorts ({@code UUSH…}) and live
     * streams ({@code UULV…}), which together hold the public videos, then the uploads playlist ({@code UU…}) for
     * private and unlisted videos and anything the others miss. A playlist id of another form is read alone.
     */
    static List<String> videoPlaylists(String uploads) {
        if (uploads == null || uploads.length() < 3 || !uploads.startsWith("UU")) {
            return List.of(uploads);
        }
        String suffix = uploads.substring(2);
        return List.of("UULF" + suffix, "UUSH" + suffix, "UULV" + suffix, uploads);
    }

    /** First day of per-video daily values for a run: its own first day, at most video-history-days back. */
    private LocalDate videoDailyFrom(CollectionRequest request) {
        LocalDate oldest = request.to().minusDays(properties.videoHistoryDays() - 1L);
        return request.from().isAfter(oldest) ? request.from() : oldest;
    }

    /** Adds YouTube Analytics values to each video of the batch; returns the number of API calls. */
    private int addVideoAnalytics(AccountContext account, CollectionRequest request, SecretValue token,
            Map<String, VideoValues> drafts, LocalDate today, List<String> warnings) {
        String channelId = account.externalAccountId();
        LocalDate to = request.to();
        LocalDate dailyFrom = videoDailyFrom(request);
        List<String> ids = List.copyOf(drafts.keySet());
        int calls = 0;
        boolean failed = false;
        // The per-video daily columns; reduced to the earlier set for the rest of the call if YouTube refuses the others.
        java.util.concurrent.atomic.AtomicReference<Map<String, String>> dailyMetrics =
                new java.util.concurrent.atomic.AtomicReference<>(VIDEO_DAILY_METRICS);
        for (int start = 0; start < ids.size(); start += properties.videoBatchSize()) {
            List<String> batch = ids.subList(start, Math.min(start + properties.videoBatchSize(), ids.size()));
            String filter = "video==" + String.join(",", batch);
            // One failing batch (YouTube answers HTTP 500 now and then) skips only that batch.
            try {
                YouTubeAnalyticsReport lifetime = retryOnce(() -> api.query(channelId, YOUTUBE_EPOCH, to,
                        String.join(",", VIDEO_LIFETIME_METRICS.keySet()), "video", filter, null, null, token));
                calls++;
                Set<String> watched = new java.util.HashSet<>();
                forEachVideoRow(lifetime, (videoId, row) -> {
                    watched.add(videoId);
                    VIDEO_LIFETIME_METRICS.forEach((apiName, code) -> value(lifetime, row, apiName).ifPresent(v ->
                            drafts.get(videoId).metrics.add(MetricObservation.snapshot(code, today, v,
                                    AccessMode.AUTHORIZED, Set.of()))));
                }, drafts);
                // A video YouTube returns no row for has never been watched.
                batch.stream().filter(id -> !watched.contains(id)).forEach(id -> drafts.get(id).metrics.add(
                        MetricObservation.snapshot("youtube.video.lifetime_watch_time", today, BigDecimal.ZERO,
                                AccessMode.AUTHORIZED, Set.of())));

                calls += optional(() -> {
                    YouTubeAnalyticsReport types = api.query(channelId, YOUTUBE_EPOCH, to, "views",
                            "video,creatorContentType", filter, "-views", 200, token);
                    applyContentTypes(types, drafts);
                    return 1;
                }, "video content types");

                long chunkDays = Math.max(1, properties.videoDayCellLimit() / batch.size());
                LocalDate chunkStart = dailyFrom;
                while (!chunkStart.isAfter(to)) {
                    LocalDate chunkEnd = chunkStart.plusDays(chunkDays - 1);
                    if (chunkEnd.isAfter(to)) {
                        chunkEnd = to;
                    }
                    LocalDate dailyStart = chunkStart;
                    LocalDate dailyEnd = chunkEnd;
                    YouTubeAnalyticsReport daily = videoDailyReport(channelId, dailyStart, dailyEnd, filter, token,
                            dailyMetrics);
                    calls++;
                    int dayIndex = daily.columnIndex("day");
                    forEachVideoRow(dayIndex < 0 ? new YouTubeAnalyticsReport(null, null) : daily, (videoId, row) -> {
                        LocalDate day = LocalDate.parse(String.valueOf(row.get(dayIndex)));
                        // Days without views are not stored; a missing day means zero.
                        VIDEO_DAILY_METRICS.forEach((apiName, code) -> value(daily, row, apiName)
                                .filter(v -> v.signum() != 0)
                                .ifPresent(v -> drafts.get(videoId).metrics.add(
                                        MetricObservation.daily(code, day, v, AccessMode.AUTHORIZED))));
                    }, drafts);
                    chunkStart = chunkEnd.plusDays(1);
                }
            } catch (PlatformUnavailableException | PlatformContractException e) {
                log.warn("Per-video YouTube Analytics failed for {} ({} videos): {}", channelId, batch.size(), e.getMessage());
                failed = true;
            }
        }
        if (failed) {
            warnings.add("YouTube did not return per-video analytics for some videos; they will be retried on the next sync.");
        }
        return calls;
    }

    /**
     * Per-video daily values for a batch of videos. If YouTube refuses the engagement columns (likes, comments, shares,
     * subscribers lost), the request is repeated with the columns read before they were added, and the rest of the
     * call keeps to those.
     */
    private YouTubeAnalyticsReport videoDailyReport(String channelId, LocalDate from, LocalDate to, String filter,
            SecretValue token, java.util.concurrent.atomic.AtomicReference<Map<String, String>> metrics) {
        try {
            return retryOnce(() -> api.query(channelId, from, to, String.join(",", metrics.get().keySet()), "day,video",
                    filter, "day", null, token));
        } catch (PlatformContractException e) {
            if (metrics.get() == VIDEO_DAILY_BASE_METRICS) {
                throw e;
            }
            log.warn("YouTube refused per-video engagement columns for {}; reading views, watch time and subscribers "
                    + "gained only: {}", channelId, e.getMessage());
            metrics.set(VIDEO_DAILY_BASE_METRICS);
            return retryOnce(() -> api.query(channelId, from, to, String.join(",", VIDEO_DAILY_BASE_METRICS.keySet()),
                    "day,video", filter, "day", null, token));
        }
    }

    /** Runs a YouTube Analytics request, repeating it once after a short pause when YouTube is briefly unavailable. */
    private static <T> T retryOnce(Supplier<T> request) {
        try {
            return request.get();
        } catch (PlatformUnavailableException e) {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw e;
            }
            return request.get();
        }
    }

    private static void applyContentTypes(YouTubeAnalyticsReport report, Map<String, VideoValues> drafts) {
        int typeIndex = report.columnIndex("creatorContentType");
        int viewsIndex = report.columnIndex("views");
        if (typeIndex < 0 || viewsIndex < 0) {
            return;
        }
        Map<String, BigDecimal> best = new HashMap<>();
        forEachVideoRow(report, (videoId, row) -> {
            BigDecimal views = number(row.get(viewsIndex));
            if (best.get(videoId) == null || views.compareTo(best.get(videoId)) > 0) {
                best.put(videoId, views);
                drafts.get(videoId).type = contentType(String.valueOf(row.get(typeIndex)));
            }
        }, drafts);
    }

    /** creatorContentType values ("shorts", "liveStream", "videoOnDemand", or the upper-case enum names). */
    static ContentType contentType(String value) {
        String v = value == null ? "" : value.toLowerCase(Locale.ROOT).replace("_", "");
        if (v.startsWith("short")) {
            return ContentType.SHORT;
        }
        if (v.startsWith("live")) {
            return ContentType.LIVE;
        }
        return ContentType.VIDEO;
    }

    private static void forEachVideoRow(YouTubeAnalyticsReport report,
            java.util.function.BiConsumer<String, List<Object>> action, Map<String, ?> drafts) {
        int videoIndex = report.columnIndex("video");
        if (report.rows() == null || videoIndex < 0) {
            return;
        }
        for (List<Object> row : report.rows()) {
            String videoId = String.valueOf(row.get(videoIndex));
            if (drafts.containsKey(videoId)) {
                action.accept(videoId, row);
            }
        }
    }

    /**
     * Views of all videos since the channel was created, as YouTube Analytics reports them (what YouTube Studio shows),
     * beside the Data API's public-videos count. Optional: a failure leaves it out of this run.
     */
    private Optional<MetricObservation> lifetimeViews(String channelId, LocalDate created, LocalDate to, SecretValue token) {
        try {
            LocalDate from = created != null && created.isAfter(YOUTUBE_EPOCH) ? created : YOUTUBE_EPOCH;
            YouTubeAnalyticsReport total = api.report(channelId, from, to, "views", null, token);
            if (total.rows() == null || total.rows().isEmpty() || total.rows().getFirst().isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(MetricObservation.snapshot(LIFETIME_VIEWS_CODE, LocalDate.now(clock.withZone(REPORTING_ZONE)),
                    number(total.rows().getFirst().getFirst()), AccessMode.AUTHORIZED, Set.of()));
        } catch (PlatformUnavailableException | PlatformContractException e) {
            log.debug("YouTube lifetime views unavailable for {}: {}", channelId, e.getMessage());
            return Optional.empty();
        }
    }

    // ---- Impressions (YouTube Reporting API) -------------------------------------------------------------------

    /**
     * Reads new daily reach reports: makes sure the channel has a report job (YouTube starts generating files about
     * two days after the job is created, including the 30 days before it), downloads the files created since the
     * last run and turns them into daily channel impressions and per-video impressions and click-through rates.
     * Problems here never fail the sync: they become a warning and are retried next time.
     */
    private CollectionResult collectReach(CollectionRequest request, SecretValue token) {
        Map<String, String> updates = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        List<MetricObservation> channelDaily = new ArrayList<>();
        List<ContentMetricsUpdate> videoUpdates = new ArrayList<>();
        List<AvailabilityCheck> reachChecks = new ArrayList<>();
        int[] calls = {0};
        String next = null;
        try {
            // The Reporting API serves only the sign-in's own channel: a managed channel has no impressions here.
            // The Reporting API and the Data API answer HTTP 500 now and then: each request is repeated once.
            YouTubeChannelListResponse own = retryOnce(() -> api.myChannels(token));
            calls[0]++;
            if (own.items() == null || own.items().stream().noneMatch(c -> request.account().externalAccountId().equals(c.id()))) {
                updates.put(STATE_REACH_NOT_OWNER, "true");
                return new CollectionResult(List.of(), List.of(), null, calls[0], calls[0], List.of(), List.of(), updates);
            }
            if (request.state().containsKey(STATE_REACH_NOT_OWNER)) {
                updates.put(STATE_REACH_NOT_OWNER, "");
            }
            String jobId = blankToNull(request.state().get(STATE_REACH_JOB));
            if (jobId == null || blankToNull(request.state().get(STATE_REACH_JOB_CREATED)) == null) {
                // Jobs created before their creation time was remembered are looked up once to learn it.
                YouTubeReportingJobList.Job job = findOrCreateReachJob(jobId, token, calls);
                jobId = job.id();
                updates.put(STATE_REACH_JOB, jobId);
                updates.put(STATE_REACH_JOB_CREATED, instant(job.createTime()) != null ? job.createTime()
                        : clock.instant().toString());
            }
            Instant createdAfter = instant(request.state().get(STATE_REACH_CREATED_AFTER));
            List<YouTubeReportList.Report> reports = new ArrayList<>();
            String pageToken = null;
            do {
                YouTubeReportList page;
                try {
                    String listToken = pageToken;
                    String reachJob = jobId;
                    page = retryOnce(() -> api.reports(reachJob, createdAfter, listToken, token));
                    calls[0]++;
                } catch (PlatformContractException e) {
                    if (isNotFound(e)) {
                        // The job was deleted on YouTube's side: forget it so the next sync creates a new one.
                        updates.put(STATE_REACH_JOB, "");
                        updates.put(STATE_REACH_JOB_CREATED, "");
                        warnings.add("The YouTube impressions report job was missing; it will be created again on the next sync.");
                        return new CollectionResult(List.of(), List.of(), null, calls[0], calls[0], warnings, List.of(), updates,
                                List.of(), List.of(AvailabilityCheck.failed(CATEGORY_IMPRESSIONS, null, null,
                                        "The impressions report job was missing on YouTube; it is created again.")));
                    }
                    throw e;
                }
                if (page.reports() != null) {
                    page.reports().stream().filter(r -> r.downloadUrl() != null && r.createTime() != null)
                            .forEach(reports::add);
                }
                pageToken = page.nextPageToken();
            } while (pageToken != null);
            reports.sort(Comparator.comparing((YouTubeReportList.Report r) -> instant(r.createTime()),
                    Comparator.nullsFirst(Comparator.naturalOrder())));

            // Download a bounded number of files per call, never splitting files created at the same moment
            // (the next listing asks for files created strictly after the last one handled).
            int end = Math.min(REACH_REPORTS_PER_CALL, reports.size());
            while (end < reports.size() && Objects.equals(reports.get(end).createTime(), reports.get(end - 1).createTime())) {
                end++;
            }
            List<YouTubeReportList.Report> chunk = reports.subList(0, end);
            Map<LocalDate, BigDecimal> daily = new TreeMap<>();
            Map<String, Map<LocalDate, BigDecimal[]>> perVideo = new LinkedHashMap<>();
            for (YouTubeReportList.Report report : chunk) {
                String csv = retryOnce(() -> api.downloadReport(report.downloadUrl(), token));
                calls[0]++;
                YouTubeReachReportParser.Result parsed = YouTubeReachReportParser.parse(csv, properties.impressionsCtrScale());
                Map<LocalDate, BigDecimal> fileTotals = new HashMap<>();
                LocalDate fileDay = reportDay(report);
                if (fileDay != null) {
                    fileTotals.put(fileDay, BigDecimal.ZERO);
                }
                for (YouTubeReachReportParser.Row row : parsed.rows()) {
                    if (row.channelId() != null && !row.channelId().isEmpty()
                            && !row.channelId().equals(request.account().externalAccountId())) {
                        continue;
                    }
                    fileTotals.merge(row.date(), row.impressions(), BigDecimal::add);
                    perVideo.computeIfAbsent(row.videoId(), k -> new TreeMap<>())
                            .put(row.date(), new BigDecimal[] {row.impressions(), row.ctr()});
                }
                // A regenerated file for a day replaces the earlier one.
                daily.putAll(fileTotals);
            }
            daily.forEach((day, value) -> channelDaily.add(
                    MetricObservation.daily(IMPRESSIONS_CODE, day, value, AccessMode.AUTHORIZED)));
            perVideo.forEach((videoId, days) -> {
                List<MetricObservation> metrics = new ArrayList<>();
                days.forEach((day, values) -> {
                    metrics.add(MetricObservation.daily(VIDEO_IMPRESSIONS_CODE, day, values[0], AccessMode.AUTHORIZED));
                    if (values[1] != null) {
                        metrics.add(MetricObservation.daily(VIDEO_CTR_CODE, day, values[1], AccessMode.AUTHORIZED));
                    }
                });
                videoUpdates.add(new ContentMetricsUpdate(videoId, metrics));
            });
            if (!chunk.isEmpty()) {
                updates.put(STATE_REACH_CREATED_AFTER, chunk.getLast().createTime());
            }
            next = end < reports.size() ? REACH_CURSOR : null;
            TreeMap<LocalDate, BigDecimal> days = new TreeMap<>(daily);
            reachChecks.add(AvailabilityCheck.ok(CATEGORY_IMPRESSIONS, days.isEmpty() ? null : days.firstKey(),
                    days.isEmpty() ? null : days.lastKey()));
        } catch (PlatformUnavailableException | PlatformContractException | PlatformNotConfiguredException
                | InsufficientPermissionException | IllegalArgumentException e) {
            log.warn("YouTube impressions reports unavailable for {}: {}", request.account().externalAccountId(),
                    e.getMessage());
            warnings.add("Impressions could not be read from the YouTube Reporting API this time: " + e.getMessage());
            reachChecks.add(AvailabilityCheck.failed(CATEGORY_IMPRESSIONS, null, null,
                    "Impressions could not be read from the YouTube Reporting API: " + e.getMessage()));
            next = null;
        }
        return new CollectionResult(channelDaily, List.of(), next, calls[0], calls[0], warnings, videoUpdates, updates,
                List.of(), reachChecks);
    }

    /** The channel's reach report job: the known one, another existing one, or a new one. */
    private YouTubeReportingJobList.Job findOrCreateReachJob(String knownId, SecretValue token, int[] calls) {
        YouTubeReportingJobList.Job first = null;
        String pageToken = null;
        do {
            YouTubeReportingJobList jobs = api.reportingJobs(pageToken, token);
            calls[0]++;
            for (YouTubeReportingJobList.Job job : jobs.jobs() == null ? List.<YouTubeReportingJobList.Job>of() : jobs.jobs()) {
                if (!REACH_REPORT_TYPE.equals(job.reportTypeId()) || job.id() == null) {
                    continue;
                }
                if (job.id().equals(knownId)) {
                    return job;
                }
                first = first == null ? job : first;
            }
            pageToken = jobs.nextPageToken();
        } while (pageToken != null);
        if (first != null) {
            return first;
        }
        YouTubeReportingJobList.Job created = api.createReportingJob(REACH_REPORT_TYPE, REACH_JOB_NAME, token);
        calls[0]++;
        if (created == null || created.id() == null) {
            throw new PlatformContractException("YouTube did not return the new report job.", "reportJobMissing", null);
        }
        log.info("Created a YouTube reach report job; the first reports arrive in about two days.");
        return created;
    }

    private static LocalDate reportDay(YouTubeReportList.Report report) {
        Instant start = instant(report.startTime());
        return start == null ? null : start.atZone(REPORTING_ZONE).toLocalDate();
    }

    private static Instant instant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value.trim()).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // ---- Range totals and audience -----------------------------------------------------------------------------

    @Override
    public Optional<MetricObservation> queryRangeTotal(AccountContext account, String metricCode, LocalDate from,
            LocalDate to) {
        if (account.accessMode() != AccessMode.AUTHORIZED) {
            return Optional.empty();
        }
        String apiName = java.util.stream.Stream.of(ANALYTICS_METRICS, CARD_METRICS)
                .flatMap(m -> m.entrySet().stream()).filter(e -> e.getValue().equals(metricCode))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (apiName == null) {
            return Optional.empty();
        }
        YouTubeAnalyticsReport report = api.report(account.externalAccountId(), from, to, apiName, null, token(account));
        if (report.rows() == null || report.rows().isEmpty() || report.rows().getFirst().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new MetricObservation(metricCode, PeriodType.DAY, from, to, "", "",
                scaled(apiName, number(report.rows().getFirst().getFirst())), AccessMode.AUTHORIZED, Set.of()));
    }

    /**
     * Views by country, city, device, operating system, traffic source, content type (Shorts, videos, live), playback location and
     * subscription status, and viewer share by age and gender (YouTube Analytics API, signed-in channels). The
     * newer breakdowns are optional: one YouTube refuses is left out instead of hiding the others.
     */
    @Override
    public Optional<AudienceReport> audience(AccountContext account, LocalDate from, LocalDate to) {
        if (!analyticsAuthorized(account)) {
            return Optional.empty();
        }
        SecretValue token = token(account);
        String channel = account.externalAccountId();
        List<AudienceReport.Breakdown> breakdowns = new ArrayList<>();
        breakdowns.add(new AudienceReport.Breakdown("country", "Countries", "Views", "COUNT",
                topRows(api.report(channel, from, to, "views", "country", token), "country", "views", 15,
                        code -> countryName(String.valueOf(code)))));
        optionalBreakdown(breakdowns, () -> new AudienceReport.Breakdown("city", "Cities", "Views", "COUNT",
                topRows(api.query(channel, from, to, "views", "city", null, "-views", 25, token), "city", "views", 15,
                        String::valueOf)));
        breakdowns.add(new AudienceReport.Breakdown("device", "Devices", "Views", "COUNT",
                topRows(api.report(channel, from, to, "views", "deviceType", token), "deviceType", "views", 10,
                        type -> humanize(String.valueOf(type)))));
        breakdowns.add(new AudienceReport.Breakdown("traffic_source", "Traffic sources", "Views", "COUNT",
                topRows(api.report(channel, from, to, "views", "insightTrafficSourceType", token),
                        "insightTrafficSourceType", "views", 15, type -> trafficSourceName(String.valueOf(type)))));
        optionalBreakdown(breakdowns, () -> new AudienceReport.Breakdown("operating_system", "Operating systems",
                "Views", "COUNT", topRows(api.report(channel, from, to, "views", "operatingSystem", token),
                        "operatingSystem", "views", 10, os -> operatingSystemName(String.valueOf(os)))));
        optionalBreakdown(breakdowns, () -> new AudienceReport.Breakdown("content_type", "Shorts, videos and live",
                "Views", "COUNT", topRows(api.report(channel, from, to, "views", "creatorContentType", token),
                        "creatorContentType", "views", 10, type -> contentTypeName(String.valueOf(type)))));
        optionalBreakdown(breakdowns, () -> new AudienceReport.Breakdown("playback_location", "Playback locations",
                "Views", "COUNT", topRows(api.report(channel, from, to, "views", "insightPlaybackLocationType", token),
                        "insightPlaybackLocationType", "views", 10, type -> playbackLocationName(String.valueOf(type)))));
        optionalBreakdown(breakdowns, () -> new AudienceReport.Breakdown("subscribed_status", "Subscribers and others",
                "Views", "COUNT", topRows(api.report(channel, from, to, "views", "subscribedStatus", token),
                        "subscribedStatus", "views", 2, status -> "SUBSCRIBED".equals(String.valueOf(status))
                                ? "Subscribed viewers" : "Not subscribed")));
        YouTubeAnalyticsReport ageGender = api.report(channel, from, to, "viewerPercentage", "ageGroup,gender", token);
        List<AudienceReport.Row> ageRows = new ArrayList<>();
        int age = ageGender.columnIndex("ageGroup");
        int gender = ageGender.columnIndex("gender");
        int share = ageGender.columnIndex("viewerPercentage");
        if (ageGender.rows() != null && age >= 0 && gender >= 0 && share >= 0) {
            for (List<Object> row : ageGender.rows()) {
                String ageValue = String.valueOf(row.get(age));
                String genderValue = String.valueOf(row.get(gender));
                ageRows.add(new AudienceReport.Row(ageValue + "|" + genderValue,
                        ageValue.replace("age", "").replace("-", "–") + " · " + humanize(genderValue),
                        number(row.get(share))));
            }
        }
        breakdowns.add(new AudienceReport.Breakdown("age_gender", "Age and gender", "Share of viewers", "PERCENT", ageRows));
        return Optional.of(new AudienceReport(breakdowns));
    }

    private static void optionalBreakdown(List<AudienceReport.Breakdown> target, Supplier<AudienceReport.Breakdown> query) {
        try {
            target.add(query.get());
        } catch (PlatformUnavailableException | PlatformContractException e) {
            log.debug("Optional YouTube audience breakdown unavailable: {}", e.getMessage());
        }
    }

    private static int optional(Supplier<Integer> query, String what) {
        try {
            return query.get();
        } catch (PlatformUnavailableException | PlatformContractException e) {
            log.debug("Optional YouTube query ({}) unavailable: {}", what, e.getMessage());
            return 1;
        }
    }

    private static List<AudienceReport.Row> topRows(YouTubeAnalyticsReport report, String dimension, String metric,
            int limit, Function<Object, String> label) {
        int key = report.columnIndex(dimension);
        int value = report.columnIndex(metric);
        if (report.rows() == null || key < 0 || value < 0) {
            return List.of();
        }
        return report.rows().stream()
                .map(row -> new AudienceReport.Row(String.valueOf(row.get(key)), label.apply(row.get(key)), number(row.get(value))))
                .sorted(Comparator.comparing(AudienceReport.Row::value).reversed())
                .limit(limit).toList();
    }

    /** Names YouTube Studio uses for the insightTrafficSourceType values; unknown values are humanized. */
    private static final Map<String, String> TRAFFIC_SOURCE_NAMES = Map.ofEntries(
            Map.entry("ADVERTISING", "YouTube advertising"),
            Map.entry("ANNOTATION", "Annotations"),
            Map.entry("CAMPAIGN_CARD", "Campaign cards"),
            Map.entry("END_SCREEN", "End screens"),
            Map.entry("EXT_URL", "External"),
            Map.entry("HASHTAGS", "Hashtag pages"),
            Map.entry("LIVE_REDIRECT", "Live redirects"),
            Map.entry("NO_LINK_EMBEDDED", "Embedded players"),
            Map.entry("NO_LINK_OTHER", "Direct or unknown"),
            Map.entry("NOTIFICATION", "Notifications"),
            Map.entry("PLAYLIST", "Playlists"),
            Map.entry("PRODUCT_PAGE", "Product pages"),
            Map.entry("PROMOTED", "Promoted"),
            Map.entry("RELATED_VIDEO", "Suggested videos"),
            Map.entry("SHORTS", "Shorts feed"),
            Map.entry("SOUND_PAGE", "Sound pages"),
            Map.entry("SUBSCRIBER", "Browse features"),
            Map.entry("VIDEO_REMIXES", "Remixes"),
            Map.entry("WATCH_WITH", "Watch With (shared viewing)"),
            Map.entry("YT_CHANNEL", "Channel pages"),
            Map.entry("YT_OTHER_PAGE", "Other YouTube features"),
            Map.entry("YT_PLAYLIST_PAGE", "Playlist pages"),
            Map.entry("YT_SEARCH", "YouTube search"));

    /** Names for the insightPlaybackLocationType values; unknown values are humanized. */
    private static final Map<String, String> PLAYBACK_LOCATION_NAMES = Map.ofEntries(
            Map.entry("WATCH", "YouTube watch page"),
            Map.entry("BROWSE", "Browse features (home, subscriptions)"),
            Map.entry("CHANNEL", "Channel pages"),
            Map.entry("EMBEDDED", "Embedded on other websites and apps"),
            Map.entry("EXTERNAL_APP", "External apps"),
            Map.entry("IMMERSIVE_LIVE_FEED", "Live feed"),
            Map.entry("MOBILE", "YouTube mobile site"),
            Map.entry("SEARCH", "Search results"),
            Map.entry("SHORTS_FEED", "Shorts feed"),
            Map.entry("YT_OTHER", "Other YouTube pages"));

    /** Names for the operatingSystem values YouTube reports most; others are humanized. */
    private static final Map<String, String> OPERATING_SYSTEM_NAMES = Map.ofEntries(
            Map.entry("ANDROID", "Android"),
            Map.entry("IOS", "iOS"),
            Map.entry("WINDOWS", "Windows"),
            Map.entry("MACINTOSH", "macOS"),
            Map.entry("LINUX", "Linux"),
            Map.entry("CHROMECAST", "Chromecast"),
            Map.entry("SMART_TV", "Smart TV"),
            Map.entry("PLAYSTATION", "PlayStation"),
            Map.entry("XBOX", "Xbox"),
            Map.entry("TIZEN", "Tizen"),
            Map.entry("WEBOS", "webOS"),
            Map.entry("KAIOS", "KaiOS"),
            Map.entry("OTHER", "Other"));

    static String operatingSystemName(String value) {
        return OPERATING_SYSTEM_NAMES.getOrDefault(value, humanize(value));
    }

    static String trafficSourceName(String type) {
        return TRAFFIC_SOURCE_NAMES.getOrDefault(type, humanize(type));
    }

    static String playbackLocationName(String type) {
        return PLAYBACK_LOCATION_NAMES.getOrDefault(type, humanize(type));
    }

    static String contentTypeName(String value) {
        String v = value == null ? "" : value.toLowerCase(Locale.ROOT).replace("_", "");
        return switch (v) {
            case "shorts" -> "Shorts";
            case "videoondemand" -> "Videos";
            case "livestream" -> "Live streams";
            case "story" -> "Stories";
            default -> "Other";
        };
    }

    static String countryName(String code) {
        String name = new Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH);
        return name == null || name.isBlank() ? code : name;
    }

    static String humanize(String value) {
        String lower = value.toLowerCase(Locale.ROOT).replace('_', ' ');
        return lower.isEmpty() ? value : Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    // ---- Data policy (YouTube API Services Developer Policies) -------------------------------------------------

    @Override
    public Optional<Duration> publicDataRetention() {
        return Optional.of(Duration.ofDays(30));
    }

    @Override
    public Optional<Duration> authorizationRecheck() {
        return Optional.of(Duration.ofDays(25));
    }

    @Override
    public boolean derivedMetricsAllowed() {
        return false;
    }

    @Override
    public PurgeRule onDisconnect() {
        return PurgeRule.DELETE_AUTHORIZED_DATA;
    }

    @Override
    public int settlingDays() {
        return 3;
    }

    /**
     * Daily analytics are asked for up to today in Pacific Time, YouTube's own calendar (decision #66, replacing #46):
     * YouTube returns the days it has released and leaves out the others, which stay pending and are asked for again
     * by every run until they arrive. On Nov 18, 09:00 in Phnom Penh (Nov 17 in Los Angeles) a run asks up to Nov 17;
     * Nov 18 is asked for from 15:00 Phnom Penh time, when it starts in Los Angeles. No delay is assumed.
     */
    @Override
    public boolean collectsToday() {
        return true;
    }

    /**
     * Runs ask up to the newest calendar date anywhere (decision #67), so on Nov 18 in Phnom Penh Nov 18 is asked for
     * although it starts in Los Angeles only at 15:00 Phnom Penh time. YouTube returns no rows for it until released.
     * Should YouTube refuse an end date after its own today, the API client repeats the request up to that day.
     */
    @Override
    public boolean asksNewestDateAnywhere() {
        return true;
    }

    /** YouTube restates older days (for example TV co-views added to views on 2026-11-16); see history refresh. */
    @Override
    public boolean revisesHistory() {
        return true;
    }

    /** The YouTube Analytics API covers a channel's whole life (YouTube started in 2005). */
    @Override
    public Duration maxHistory() {
        // Ranges end on the newest date anywhere, so this many days (both ends included) reach back to YOUTUBE_EPOCH.
        return Duration.ofDays(java.time.temporal.ChronoUnit.DAYS.between(YOUTUBE_EPOCH,
                LocalDate.now(clock.withZone(NEWEST_DATE_ZONE))) + 1);
    }

    @Override
    public boolean backfillFullHistory() {
        return true;
    }

    @Override
    public int backfillVersion() {
        return BACKFILL_VERSION;
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private static boolean analyticsAuthorized(AccountContext account) {
        return account.accessMode() == AccessMode.AUTHORIZED && account.grantedScopes().contains(SCOPE_ANALYTICS);
    }

    private SecretValue token(AccountContext account) {
        if (account.accessMode() == AccessMode.AUTHORIZED) {
            return account.requireCredentials().accessToken();
        }
        if (!properties.hasApiKey()) {
            throw new PlatformNotConfiguredException("YouTube API key (YOUTUBE_API_KEY) is not configured.");
        }
        return null;
    }

    private YouTubeChannelListResponse.Channel channel(String channelId, SecretValue token) {
        YouTubeChannelListResponse response = api.channelsById(channelId, token);
        if (response.items() == null || response.items().isEmpty()) {
            throw new PlatformContractException("YouTube channel " + channelId + " was not found.", "channelNotFound", null);
        }
        return response.items().getFirst();
    }

    private static LocalDate channelCreated(YouTubeChannelListResponse.Channel channel) {
        if (channel.snippet() == null) {
            return null;
        }
        Instant created = instant(channel.snippet().publishedAt());
        return created == null ? null : created.atZone(REPORTING_ZONE).toLocalDate();
    }

    private static boolean isNotFound(PlatformApiException e) {
        return "playlistNotFound".equals(e.getPlatformErrorCode()) || "notFound".equals(e.getPlatformErrorCode())
                || (e.getCause() instanceof RestClientResponseException r && r.getStatusCode().value() == 404);
    }

    private List<MetricObservation> snapshot(YouTubeChannelListResponse.Channel channel, AccessMode basis,
            List<String> warnings) {
        LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
        List<MetricObservation> result = new ArrayList<>();
        YouTubeChannelListResponse.Statistics stats = channel.statistics();
        if (stats == null) {
            return result;
        }
        if (Boolean.TRUE.equals(stats.hiddenSubscriberCount())) {
            warnings.add("The channel hides its subscriber count.");
        } else if (stats.subscriberCount() != null) {
            // Public subscriber counts are rounded down to three significant figures by YouTube.
            result.add(MetricObservation.snapshot("youtube.channel.subscribers", today, number(stats.subscriberCount()),
                    basis, EnumSet.of(QualityFlag.ROUNDED)));
        }
        if (stats.viewCount() != null) {
            result.add(MetricObservation.snapshot("youtube.channel.total_views", today, number(stats.viewCount()), basis, Set.of()));
        }
        if (stats.videoCount() != null) {
            result.add(MetricObservation.snapshot("youtube.channel.video_count", today, number(stats.videoCount()), basis, Set.of()));
        }
        return result;
    }

    /**
     * Views and watch time per traffic source and day. If YouTube refuses watch time in this report, views alone are
     * read, as before.
     */
    private YouTubeAnalyticsReport trafficReport(String channelId, LocalDate from, LocalDate to, SecretValue token) {
        try {
            return api.report(channelId, from, to, "views,estimatedMinutesWatched", "day,insightTrafficSourceType", token);
        } catch (PlatformContractException e) {
            log.warn("YouTube refused watch time by traffic source for {}; reading views only: {}", channelId,
                    e.getMessage());
            return api.report(channelId, from, to, "views", "day,insightTrafficSourceType", token);
        }
    }

    /** Daily card metrics; empty when YouTube refuses them (they are optional and never fail a sync). */
    private Optional<YouTubeAnalyticsReport> cardReport(String channelId, LocalDate from, LocalDate to,
            SecretValue token) {
        try {
            return Optional.of(api.report(channelId, from, to, String.join(",", CARD_METRICS.keySet()), "day", token));
        } catch (PlatformContractException | PlatformUnavailableException e) {
            log.debug("YouTube card metrics unavailable for {}: {}", channelId, e.getMessage());
            return Optional.empty();
        }
    }

    private List<MetricObservation> parseDaily(YouTubeAnalyticsReport report, Map<String, String> metrics) {
        List<MetricObservation> result = new ArrayList<>();
        int dayIndex = report.columnIndex("day");
        if (report.rows() == null || dayIndex < 0) {
            return result;
        }
        for (List<Object> row : report.rows()) {
            LocalDate day = LocalDate.parse(String.valueOf(row.get(dayIndex)));
            metrics.forEach((apiName, code) -> value(report, row, apiName)
                    .ifPresent(v -> result.add(MetricObservation.daily(code, day, v, AccessMode.AUTHORIZED))));
        }
        return result;
    }

    /** The row's value of an API metric, converted to the catalogue's unit (percentages become fractions). */
    private static Optional<BigDecimal> value(YouTubeAnalyticsReport report, List<Object> row, String apiName) {
        int index = report.columnIndex(apiName);
        if (index < 0 || index >= row.size() || row.get(index) == null) {
            return Optional.empty();
        }
        return Optional.of(scaled(apiName, number(row.get(index))));
    }

    private static BigDecimal scaled(String apiName, BigDecimal value) {
        return PERCENT_METRICS.contains(apiName) ? value.divide(HUNDRED, MathContext.DECIMAL64) : value;
    }

    private List<MetricObservation> parseTraffic(YouTubeAnalyticsReport report) {
        List<MetricObservation> result = new ArrayList<>();
        int dayIndex = report.columnIndex("day");
        int sourceIndex = report.columnIndex("insightTrafficSourceType");
        int viewsIndex = report.columnIndex("views");
        int minutesIndex = report.columnIndex("estimatedMinutesWatched");
        if (report.rows() == null || dayIndex < 0 || sourceIndex < 0 || viewsIndex < 0) {
            return result;
        }
        for (List<Object> row : report.rows()) {
            LocalDate day = LocalDate.parse(String.valueOf(row.get(dayIndex)));
            String source = String.valueOf(row.get(sourceIndex));
            result.add(new MetricObservation(TRAFFIC_CODE, PeriodType.DAY, day, day, "insightTrafficSourceType",
                    source, number(row.get(viewsIndex)), AccessMode.AUTHORIZED, Set.of()));
            if (minutesIndex >= 0 && minutesIndex < row.size() && row.get(minutesIndex) != null) {
                result.add(new MetricObservation(TRAFFIC_WATCH_TIME_CODE, PeriodType.DAY, day, day,
                        "insightTrafficSourceType", source, number(row.get(minutesIndex)), AccessMode.AUTHORIZED, Set.of()));
            }
        }
        return result;
    }

    private static List<MetricObservation> publicMetrics(YouTubeVideoListResponse.Video video, LocalDate today,
            AccessMode basis) {
        List<MetricObservation> metrics = new ArrayList<>();
        YouTubeChannelListResponse.Statistics stats = video.statistics();
        if (stats != null) {
            if (stats.viewCount() != null) {
                metrics.add(MetricObservation.snapshot("youtube.video.views", today, number(stats.viewCount()), basis, Set.of()));
            }
            if (stats.likeCount() != null) {
                metrics.add(MetricObservation.snapshot("youtube.video.likes", today, number(stats.likeCount()), basis, Set.of()));
            }
            if (stats.commentCount() != null) {
                metrics.add(MetricObservation.snapshot("youtube.video.comments", today, number(stats.commentCount()), basis, Set.of()));
            }
        }
        return metrics;
    }

    /** Analytics values of one stored video collected so far, and its type with the most views (null if unknown). */
    private static final class VideoValues {
        private final List<MetricObservation> metrics = new ArrayList<>();
        private ContentType type;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    static BigDecimal number(Object value) {
        return new BigDecimal(String.valueOf(value));
    }

    private static Map<String, String> orderedMap(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return java.util.Collections.unmodifiableMap(map);
    }
}
