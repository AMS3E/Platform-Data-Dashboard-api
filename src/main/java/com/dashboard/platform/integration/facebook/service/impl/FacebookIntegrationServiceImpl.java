package com.dashboard.platform.integration.facebook.service.impl;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.facebook.client.GraphApiClient;
import com.dashboard.platform.integration.facebook.config.FacebookProperties;
import com.dashboard.platform.integration.facebook.dto.GraphDtos;
import com.dashboard.platform.integration.facebook.service.FacebookIntegrationService;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.AuthorizationCallback;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import com.dashboard.platform.integration.spi.CollectionRequest;
import com.dashboard.platform.integration.spi.CollectionResult;
import com.dashboard.platform.integration.spi.ContentObservation;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.MetricCapability;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.PlatformUnavailableException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.AudienceReport;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenSet;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
public class FacebookIntegrationServiceImpl implements FacebookIntegrationService {

    static final String SCOPE_SHOW_LIST = "pages_show_list";
    static final String SCOPE_READ_ENGAGEMENT = "pages_read_engagement";
    static final String SCOPE_READ_INSIGHTS = "read_insights";
    /** Page task required to read Page insights. */
    static final String TASK_ANALYZE = "ANALYZE";
    /** Meta reports daily Page insights in Pacific Time (end_time is the following midnight PT). */
    static final ZoneId REPORTING_ZONE = ZoneId.of("America/Los_Angeles");
    /** Graph limits since/until to 90 days per request. */
    static final int INSIGHTS_CHUNK_DAYS = 89;
    static final int POSTS_PAGE_SIZE = 25;
    private static final int MAX_DISCOVERY_PAGES = 10;
    private static final int MAX_TITLE_LENGTH = 1000;
    private static final Duration SIGNED_REQUEST_MAX_AGE = Duration.ofDays(1);
    private static final DateTimeFormatter GRAPH_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT);

    /**
     * Daily Page insights (Graph API v27.0) → catalogue code. The removed impressions/reach metrics are not used;
     * Meta's replacements are media views ("Views") and unique media viewers ("Viewers").
     */
    static final Map<String, String> PAGE_DAILY_METRICS = orderedMap(
            "page_media_view", "facebook.views",
            "page_total_media_view_unique", "facebook.viewers",
            "page_post_engagements", "facebook.post_engagements",
            "page_views_total", "facebook.page_views",
            "page_video_views", "facebook.video_views",
            "page_daily_follows_unique", "facebook.follows",
            "page_daily_unfollows_unique", "facebook.unfollows",
            "page_actions_post_reactions_total", "facebook.reactions",
            "page_total_actions", "facebook.cta_clicks",
            "page_video_view_time", "facebook.video_view_time",
            "page_follows", "facebook.followers");
    /**
     * {@code page_follows}: the Page's follower count at the end of each Pacific day (Meta: follows minus unfollows
     * over the Page's lifetime). Stored as the Followers count of past days, so its history reaches back two years;
     * today's count stays the Page's {@code followers_count} field.
     */
    static final String FOLLOWS_HISTORY_METRIC = "page_follows";
    /** The reactions response carries the count per type too; stored as a breakdown beside the total. */
    static final String REACTIONS_METRIC = "page_actions_post_reactions_total";
    static final String REACTIONS_BY_TYPE = "facebook.reactions_by_type";
    static final String REACTION_TYPE_KEY = "reaction_type";
    /** Meta reports video view time in milliseconds; the catalogue stores seconds. */
    static final String VIDEO_VIEW_TIME_METRIC = "page_video_view_time";
    /** Page Insights need a Page with at least this many likes (Meta). */
    static final int INSIGHTS_MIN_LIKES = 100;
    /** Account state: the Page's like count at the last sync. */
    static final String STATE_PAGE_LIKES = "facebook.page.likes";
    /** Account state: "true" when the newest insights request of the last sync returned daily values. */
    static final String STATE_INSIGHTS_RETURNED = "facebook.insights.returned";
    /** Account state: insight metrics Meta rejected for this Page (comma-separated) and the day it did. */
    static final String STATE_REJECTED_METRICS = "facebook.insights.rejected";
    static final String STATE_REJECTED_ON = "facebook.insights.rejectedOn";
    /** Rejected metrics are asked for again after this many days (Meta may restore them). */
    static final int REJECTED_RECHECK_DAYS = 7;
    /** Lifetime post insights → catalogue code. */
    static final Map<String, String> POST_METRICS = orderedMap(
            "post_media_view", "facebook.post.views",
            "post_total_media_view_unique", "facebook.post.viewers",
            "post_clicks", "facebook.post.clicks",
            "post_reactions_by_type_total", "facebook.post.reactions");
    static final List<String> SNAPSHOT_METRICS = List.of("facebook.followers", "facebook.page_likes");

    private final FacebookProperties properties;
    private final GraphApiClient api;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public FacebookIntegrationServiceImpl(FacebookProperties properties, GraphApiClient api, JsonMapper jsonMapper,
            Clock clock) {
        this.properties = properties;
        this.api = api;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    @Override
    public PlatformCode platform() {
        return PlatformCode.FACEBOOK;
    }

    @Override
    public boolean isConfigured() {
        return properties.isConfigured();
    }

    // ---- OAuth (Facebook Login, manual flow) -------------------------------------------------------------------

    @Override
    public URI authorizationUrl(AuthorizationRequest request) {
        requireConfigured();
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(properties.dialogBaseUrl())
                .path("/" + properties.apiVersion() + "/dialog/oauth")
                .queryParam("client_id", properties.appId())
                .queryParam("redirect_uri", request.redirectUri().toString())
                .queryParam("state", request.state())
                .queryParam("response_type", "code");
        if (properties.usesLoginForBusiness()) {
            // Facebook Login for Business: the permissions come from the configuration; scope is not used.
            builder.queryParam("config_id", properties.loginConfigId());
        } else {
            builder.queryParam("scope", String.join(",", request.scopes()));
        }
        if (request.forceConsent()) {
            // Asks again for permissions the person declined earlier.
            builder.queryParam("auth_type", "rerequest");
        }
        return builder.encode().build().toUri();
    }

    @Override
    public TokenSet exchangeCode(AuthorizationCallback callback) {
        requireConfigured();
        GraphDtos.TokenResponse shortLived = api.exchangeCode(callback.code(), callback.redirectUri().toString());
        GraphDtos.TokenResponse longLived = api.longLivedToken(SecretValue.of(shortLived.accessToken()));
        SecretValue token = SecretValue.of(longLived.accessToken());
        GraphDtos.Me me = api.me(token);
        Set<String> granted = new LinkedHashSet<>();
        GraphDtos.PermissionList permissions = api.permissions(token);
        if (permissions.data() != null) {
            permissions.data().stream().filter(p -> "granted".equalsIgnoreCase(p.status()))
                    .forEach(p -> granted.add(p.permission()));
        }
        Instant expiresAt = longLived.expiresIn() == null || longLived.expiresIn() <= 0 ? null
                : clock.instant().plusSeconds(longLived.expiresIn());
        Optional<GraphDtos.DebugToken.Data> inspection = inspect(token, me.id());
        if (inspection.isPresent() && inspection.get().expiresAt() != null) {
            long seconds = inspection.get().expiresAt();
            expiresAt = seconds == 0 ? null : Instant.ofEpochSecond(seconds);
        }
        // There is no refresh token: the "refresh" expiry carries Meta's data-access expiry, the moment the
        // dashboard must be authorized again (Page tokens keep working until then, then stop until a reconnect).
        Instant dataAccessExpiresAt = inspection.map(GraphDtos.DebugToken.Data::dataAccessExpiresAt)
                .filter(seconds -> seconds > 0).map(Instant::ofEpochSecond).orElse(null);
        return new TokenSet(token, null, expiresAt, dataAccessExpiresAt, granted, me.id(), me.name());
    }

    /**
     * Confirms with {@code debug_token} that the token was issued to this app for this person, and reads when it and
     * Meta's data access expire. An unavailable inspection is not fatal (the expiry is then simply unknown); a token
     * issued to another app or person is refused.
     */
    private Optional<GraphDtos.DebugToken.Data> inspect(SecretValue token, String userId) {
        GraphDtos.DebugToken.Data data;
        try {
            data = api.debugToken(token).data();
        } catch (PlatformApiException e) {
            log.warn("Facebook token inspection failed ({}); the authorization end date is unknown",
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
        if ((data.appId() != null && !data.appId().equals(properties.appId()))
                || (data.userId() != null && userId != null && !data.userId().equals(userId))
                || Boolean.FALSE.equals(data.valid())) {
            throw new PlatformContractException("Facebook returned a token that is not valid for this app and person.",
                    null, null);
        }
        log.info("Facebook sign-in grants {} for {}", SCOPE_SHOW_LIST, sharedPages(data));
        return Optional.of(data);
    }

    /** How many Pages the person shared in Facebook's dialog, from {@code granular_scopes} (counts only, no ids). */
    private static String sharedPages(GraphDtos.DebugToken.Data data) {
        if (data.granularScopes() == null) {
            return "an unknown number of Pages (no granular scopes returned)";
        }
        return data.granularScopes().stream().filter(s -> SCOPE_SHOW_LIST.equals(s.scope())).findFirst()
                .map(s -> s.targetIds() == null ? "all Pages" : s.targetIds().size() + " Page(s)")
                .orElse("no Page (the permission is not in granular scopes)");
    }

    /** Meta user tokens cannot be refreshed server-side; the owner reconnects when the long-lived token expires. */
    @Override
    public Optional<TokenSet> refresh(TokenSet current) {
        return Optional.empty();
    }

    @Override
    public void revoke(TokenSet tokens) {
        if (tokens == null || tokens.accessToken() == null || !isConfigured()) {
            return;
        }
        try {
            // A Business system user's token belongs to the business portfolio and may serve other tools too:
            // disconnecting removes it from the dashboard only (the owner revokes it in Business Settings).
            if (SYSTEM_USER.equals(api.debugToken(tokens.accessToken()).data().type())) {
                log.info("Facebook system user disconnected; its token is left to the business portfolio");
                return;
            }
            api.revokePermissions(tokens.accessToken());
        } catch (RuntimeException e) {
            log.warn("Facebook permission revocation failed: {}", e.getClass().getSimpleName());
        }
    }

    static final String SYSTEM_USER = "SYSTEM_USER";

    @Override
    public boolean acceptsProvidedTokens() {
        return true;
    }

    /**
     * A Business system user token (Business Settings > System users > Generate new token). Pages are assigned to the
     * system user in the business portfolio one by one, and assigning another Page never removes one: unlike a
     * person's sign-in, there is no list that a later sign-in replaces. Checked with {@code debug_token}: issued to
     * this app, valid, a system user's, with the three read-only permissions.
     */
    @Override
    public TokenSet acceptProvidedToken(SecretValue token) {
        requireConfigured();
        GraphDtos.DebugToken.Data data = api.debugToken(token).data();
        if (data.appId() != null && !data.appId().equals(properties.appId())) {
            throw new PlatformContractException("This token was generated for another Meta app. In Business Settings, "
                    + "generate the token for the app " + properties.appId() + ".", null, null);
        }
        if (!Boolean.TRUE.equals(data.valid())) {
            throw new PlatformContractException("Facebook says this token is not valid any more (expired or revoked). "
                    + "Generate a new token for the system user.", null, null);
        }
        if (!SYSTEM_USER.equals(data.type())) {
            throw new PlatformContractException("This is not a Business system user token (Facebook reports a "
                    + (data.type() == null ? "different" : data.type()) + " token). Use Connect Facebook to sign in as "
                    + "a person, or generate the token for a system user in Business Settings.", null, null);
        }
        Set<String> granted = data.scopes() == null ? Set.of() : new LinkedHashSet<>(data.scopes());
        List<String> missing = requiredScopes().stream().filter(s -> !granted.contains(s)).sorted().toList();
        if (!missing.isEmpty()) {
            throw new PlatformContractException("The token lacks " + String.join(", ", missing) + ". Generate it again "
                    + "and tick pages_show_list, pages_read_engagement and read_insights.", null, null);
        }
        GraphDtos.Me me = api.me(token);
        Instant expiresAt = data.expiresAt() == null || data.expiresAt() == 0 ? null : Instant.ofEpochSecond(data.expiresAt());
        log.info("Facebook system user token accepted ({} permission(s), {})", granted.size(),
                expiresAt == null ? "never expires" : "expires " + expiresAt);
        String name = me.name() == null ? "Business system user" : me.name() + " (system user)";
        return new TokenSet(token, null, expiresAt, null, granted, me.id(), name);
    }

    @Override
    public boolean supportsPkce() {
        return false;
    }

    /**
     * FACEBOOK_REDIRECT_URI when set: the dashboard callback, or its https:// form on an http:// PUBLIC_BASE_URL
     * (checked at startup by {@link FacebookProperties#verifyRedirectUri(URI)}).
     */
    @Override
    public Optional<URI> configuredRedirectUri() {
        return Optional.ofNullable(properties.redirectUri()).map(uri -> URI.create(uri).normalize());
    }

    @Override
    public Set<String> requestedScopes() {
        return Set.of(SCOPE_SHOW_LIST, SCOPE_READ_ENGAGEMENT, SCOPE_READ_INSIGHTS);
    }

    @Override
    public Set<String> requiredScopes() {
        return Set.of(SCOPE_SHOW_LIST, SCOPE_READ_ENGAGEMENT, SCOPE_READ_INSIGHTS);
    }

    // ---- Discovery ---------------------------------------------------------------------------------------------

    /**
     * The Pages this sign-in can use: {@code /me/accounts}, plus every Page the person shared in Facebook's dialog that
     * {@code /me/accounts} leaves out. Meta lists a Page managed through a business portfolio under the token's
     * granular {@code pages_show_list} targets but not on {@code /me/accounts}; such a Page is read by its id with the
     * permissions already granted, so no further permission is asked for.
     */
    @Override
    public List<DiscoveredAccount> discover(TokenSet connectionTokens) {
        return discover(connectionTokens, Set.of());
    }

    /**
     * Like {@link #discover(TokenSet)}, plus each candidate (a Page this owner added before) that the sign-in can still
     * read although neither list names it: with Facebook's "all current and future Pages" choice the token names no
     * Page, and {@code /me/accounts} leaves out business-portfolio Pages. A candidate counts only when Facebook hands
     * out its Page token; for a Page that is not shared, Graph refuses even its public fields (code 100, checked on a
     * real Page on 2026-11-20).
     */
    @Override
    public List<DiscoveredAccount> discover(TokenSet connectionTokens, Set<String> candidateIds) {
        List<DiscoveredAccount> result = new ArrayList<>();
        String after = null;
        for (int page = 0; page < MAX_DISCOVERY_PAGES; page++) {
            GraphDtos.PageList pages = api.myPages(connectionTokens.accessToken(), after);
            if (pages.data() != null) {
                pages.data().forEach(p -> result.add(toDiscovered(p)));
            }
            after = pages.paging() == null || pages.paging().next() == null || pages.paging().cursors() == null
                    ? null : pages.paging().cursors().after();
            if (after == null) {
                break;
            }
        }
        int listed = result.size();
        Set<String> known = new LinkedHashSet<>();
        result.forEach(p -> known.add(p.externalAccountId()));
        SharedPages shared = sharedPages(connectionTokens.accessToken());
        for (String pageId : shared.showList()) {
            if (!known.add(pageId)) {
                continue;
            }
            try {
                result.add(toSharedDiscovered(api.sharedPage(pageId, connectionTokens.accessToken()),
                        shared.engagementShared(pageId)));
            } catch (InsufficientPermissionException e) {
                // Shared in the dialog, yet Graph refuses even the Page's name (code 10): the person has no role on the
                // Page that covers Insights. Listed with that reason instead of disappearing without explanation.
                log.warn("A Page shared with this Facebook sign-in is refused by Facebook (code {})", e.getPlatformErrorCode());
                result.add(refusedSharedPage(pageId, e.getPlatformErrorCode()));
            } catch (PlatformApiException e) {
                log.warn("A Page shared with this Facebook sign-in could not be read ({})", e.getClass().getSimpleName());
            }
        }
        int sharedById = result.size() - listed;
        int checked = 0;
        for (String pageId : candidateIds == null ? Set.<String>of() : candidateIds) {
            if (!known.add(pageId)) {
                continue;
            }
            checked++;
            if (!pageTokenAvailable(pageId, connectionTokens.accessToken())) {
                continue;
            }
            try {
                result.add(toSharedDiscovered(api.sharedPage(pageId, connectionTokens.accessToken()),
                        shared.engagementShared(pageId)));
            } catch (PlatformApiException e) {
                log.warn("An added Page this Facebook sign-in can use could not be read ({})", e.getClass().getSimpleName());
            }
        }
        log.info("Facebook listed {} Page(s) for this sign-in, {} more shared Page(s) were read by id and {} of {} added "
                        + "Page(s) checked by id are available; {} can be added", listed, sharedById,
                result.size() - listed - sharedById, checked, result.stream().filter(DiscoveredAccount::eligible).count());
        return result;
    }

    /** Whether Facebook hands out this Page's token to the sign-in, that is whether the Page is shared with this app. */
    private boolean pageTokenAvailable(String pageId, SecretValue userToken) {
        try {
            GraphDtos.Page page = api.pageToken(pageId, userToken);
            return page != null && page.accessToken() != null;
        } catch (PlatformApiException e) {
            // Code 100 for a Page that is not shared; never treated as a problem with the sign-in itself.
            return false;
        }
    }

    /**
     * Pages granted per Page in Facebook's dialog ({@code debug_token} granular scopes). {@code null} target lists mean
     * "all Pages", which {@code /me/accounts} already covers. Empty when the token cannot be inspected.
     */
    private SharedPages sharedPages(SecretValue userToken) {
        List<GraphDtos.DebugToken.GranularScope> scopes;
        try {
            GraphDtos.DebugToken.Data data = api.debugToken(userToken).data();
            scopes = data.granularScopes() == null ? List.of() : data.granularScopes();
        } catch (PlatformApiException e) {
            log.warn("Facebook token inspection for the Page list failed ({}); only /me/accounts is used",
                    e.getClass().getSimpleName());
            return new SharedPages(List.of(), null);
        }
        List<String> showList = scopes.stream().filter(s -> SCOPE_SHOW_LIST.equals(s.scope()) && s.targetIds() != null)
                .findFirst().map(GraphDtos.DebugToken.GranularScope::targetIds).orElse(List.of());
        // null: pages_read_engagement covers every Page (no target list); an empty set: not granted for any Page.
        GraphDtos.DebugToken.GranularScope engagementScope = scopes.stream()
                .filter(s -> SCOPE_READ_ENGAGEMENT.equals(s.scope())).findFirst().orElse(null);
        Set<String> engagement = engagementScope == null ? Set.of()
                : engagementScope.targetIds() == null ? null : new LinkedHashSet<>(engagementScope.targetIds());
        return new SharedPages(showList, engagement);
    }

    private record SharedPages(List<String> showList, Set<String> engagement) {

        boolean engagementShared(String pageId) {
            return engagement == null || engagement.contains(pageId);
        }
    }

    /** Reason shown for a Page that is shared in Facebook's dialog but whose data Facebook refuses to the person. */
    static final String REFUSED_PAGE_REASON = "Facebook shares this Page with the dashboard but refuses its data to your "
            + "Facebook profile (code %s): your profile has no role on this Page that includes Insights. Give it Facebook "
            + "access with full control or Insights (Page settings > Page access, or Meta Business Suite > Settings > "
            + "People > Assign assets), then reconnect.";

    /**
     * A shared Page Graph refuses to describe: only its id is known, so the id stands in for the name (the dashboard
     * shows the name it stored when the Page was added).
     */
    private DiscoveredAccount refusedSharedPage(String pageId, String platformCode) {
        return new DiscoveredAccount(pageId, AccountType.FACEBOOK_PAGE, pageId, null, null, null, REPORTING_ZONE.getId(),
                null, Set.of(), false, REFUSED_PAGE_REASON.formatted(platformCode == null ? "10" : platformCode), List.of());
    }

    /**
     * A shared Page read by its id. Graph gives no task list here, so it can be added when its engagement data was
     * shared too; without the Insights task, its sync reports the missing permission like any other Page.
     */
    private DiscoveredAccount toSharedDiscovered(GraphDtos.Page page, boolean engagementShared) {
        return toDiscovered(page, Set.of(), engagementShared, engagementShared ? null
                : "Facebook did not share this Page's engagement data. Choose Change shared Pages on Facebook and allow it.");
    }

    /** Page tokens are derived from the signed-in person's token: renewed at every sign-in, movable between sign-ins. */
    @Override
    public boolean issuesAccountCredentials() {
        return true;
    }

    @Override
    public Optional<TokenSet> accountCredentials(TokenSet connectionTokens, String externalAccountId) {
        GraphDtos.Page page = api.pageToken(externalAccountId, connectionTokens.accessToken());
        if (page.accessToken() == null || page.accessToken().isBlank()) {
            throw new InsufficientPermissionException("Facebook did not return a Page access token for this Page.",
                    null, null);
        }
        // Page tokens obtained with a long-lived user token do not expire.
        return Optional.of(new TokenSet(SecretValue.of(page.accessToken()), null, null, null,
                connectionTokens.grantedScopes(), connectionTokens.externalUserId(), connectionTokens.externalUserName()));
    }

    // ---- Collection --------------------------------------------------------------------------------------------

    @Override
    public List<MetricCapability> capabilities(AccountContext account) {
        return capabilities(account, Map.of());
    }

    /**
     * Permissions decide first. With insights granted, a daily metric is unsupported when Meta rejected it for this
     * Page (remembered from the last sync), or when the Page has fewer than 100 likes and Meta returned no daily
     * insights for it: Meta provides Page Insights only from 100 likes. Nothing is assumed before the first sync.
     */
    @Override
    public List<MetricCapability> capabilities(AccountContext account, Map<String, String> state) {
        boolean insights = account.accessMode() == AccessMode.AUTHORIZED
                && account.grantedScopes().contains(SCOPE_READ_INSIGHTS);
        boolean engagement = account.accessMode() == AccessMode.AUTHORIZED
                && account.grantedScopes().contains(SCOPE_READ_ENGAGEMENT);
        List<MetricCapability> result = new ArrayList<>();
        SNAPSHOT_METRICS.forEach(code -> result.add(new MetricCapability(code, engagement,
                engagement ? null : "The pages_read_engagement permission was not granted.")));
        String reason = "The read_insights permission was not granted.";
        Set<String> rejected = rejectedMetrics(state);
        String smallPage = smallPageReason(state);
        PAGE_DAILY_METRICS.forEach((apiName, code) -> {
            if (!FOLLOWS_HISTORY_METRIC.equals(apiName)) {
                result.add(dailyCapability(code, apiName, insights, reason, rejected, smallPage));
            }
        });
        result.add(dailyCapability(REACTIONS_BY_TYPE, REACTIONS_METRIC, insights, reason, rejected, smallPage));
        POST_METRICS.values().forEach(code -> result.add(new MetricCapability(code, insights, insights ? null : reason)));
        for (String code : List.of("facebook.post.comments", "facebook.post.shares")) {
            result.add(new MetricCapability(code, engagement, engagement ? null : "The pages_read_engagement permission was not granted."));
        }
        return result;
    }

    @Override
    public CollectionResult collectAccountMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        SecretValue token = account.requireCredentials().accessToken();
        String pageId = account.externalAccountId();
        List<MetricObservation> observations = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int calls = 0;

        Map<String, String> stateUpdates = new LinkedHashMap<>();
        LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
        if (request.cursor() == null) {
            GraphDtos.Page page = api.pageFields(pageId, token);
            calls++;
            if (page.followersCount() != null) {
                observations.add(MetricObservation.snapshot("facebook.followers", today,
                        BigDecimal.valueOf(page.followersCount()), AccessMode.AUTHORIZED, Set.of()));
            }
            if (page.fanCount() != null) {
                observations.add(MetricObservation.snapshot("facebook.page_likes", today,
                        BigDecimal.valueOf(page.fanCount()), AccessMode.AUTHORIZED, Set.of()));
                stateUpdates.put(STATE_PAGE_LIKES, String.valueOf(page.fanCount()));
            }
        }

        // Metrics Meta rejected for this Page in the last week are not asked for again yet (one failing metric
        // would otherwise turn every chunk into one request per metric).
        Set<String> previouslyRejected = recentlyRejected(request.state(), today);
        Set<String> rejected = new LinkedHashSet<>(previouslyRejected);
        // Metrics Graph answered with a temporary error when asked alone in this run: asked alone in later chunks too,
        // so they cannot fail the combined request for the others.
        Set<String> isolated = new LinkedHashSet<>();
        LocalDate chunkStart = request.cursor() != null ? LocalDate.parse(request.cursor()) : request.from();
        int pages = 0;
        int dailyValues = 0;
        boolean lastChunkReturned = false;
        while (!chunkStart.isAfter(request.to()) && pages < Math.max(1, request.pageBudget())) {
            LocalDate chunkEnd = chunkStart.plusDays(INSIGHTS_CHUNK_DAYS - 1L);
            if (chunkEnd.isAfter(request.to())) {
                chunkEnd = request.to();
            }
            InsightFetch fetch;
            try {
                fetch = fetchPageInsights(pageId, chunkStart, chunkEnd, token, warnings, rejected, isolated);
            } catch (RateLimitedException e) {
                if (observations.isEmpty() && pages == 0) {
                    throw e;
                }
                // Keep what this run already read; the next call resumes at this chunk once Meta's limit allows.
                warnings.add(e.getMessage());
                break;
            }
            calls += fetch.calls();
            List<MetricObservation> daily = parseDaily(fetch.insights(), chunkStart, chunkEnd, today);
            dailyValues += daily.size();
            lastChunkReturned = !daily.isEmpty();
            observations.addAll(daily);
            chunkStart = chunkEnd.plusDays(1);
            pages++;
        }
        String nextCursor = chunkStart.isAfter(request.to()) ? null : chunkStart.toString();
        if (pages > 0) {
            // Chunks run from old to new days, so the last one tells whether Meta has insights for this Page now.
            stateUpdates.put(STATE_INSIGHTS_RETURNED, String.valueOf(lastChunkReturned));
            boolean recheck = previouslyRejected.isEmpty() && !request.state().getOrDefault(STATE_REJECTED_METRICS, "").isBlank();
            if (!rejected.equals(previouslyRejected) || recheck) {
                stateUpdates.put(STATE_REJECTED_METRICS, String.join(",", rejected));
                stateUpdates.put(STATE_REJECTED_ON, rejected.isEmpty() ? "" : today.toString());
            }
        }
        if (pages > 0 && dailyValues == 0) {
            warnings.add("Facebook returned no daily insights for this period. Meta provides Page Insights only for "
                    + "Pages with at least " + INSIGHTS_MIN_LIKES + " likes and only for the last two years.");
        }
        return new CollectionResult(observations, List.of(), nextCursor, calls, calls, warnings, List.of(), stateUpdates);
    }

    private MetricCapability dailyCapability(String code, String apiName, boolean insights, String permissionReason,
            Set<String> rejected, String smallPage) {
        if (!insights) {
            return MetricCapability.permissionRequired(code, permissionReason);
        }
        if (rejected.contains(apiName)) {
            return MetricCapability.unsupported(code, "Facebook does not provide this metric for this Page (Meta "
                    + "rejected " + apiName + " at the last sync); it is asked for again every "
                    + REJECTED_RECHECK_DAYS + " days.");
        }
        return smallPage == null ? new MetricCapability(code, true, null) : MetricCapability.unsupported(code, smallPage);
    }

    /** Set when the Page has fewer than 100 likes and the newest insights request returned no daily values. */
    static String smallPageReason(Map<String, String> state) {
        String likes = state.get(STATE_PAGE_LIKES);
        if (likes == null || !"false".equals(state.get(STATE_INSIGHTS_RETURNED))) {
            return null;
        }
        try {
            long count = Long.parseLong(likes);
            return count >= INSIGHTS_MIN_LIKES ? null : "Meta provides Page Insights only for Pages with at least "
                    + INSIGHTS_MIN_LIKES + " likes; this Page has " + count + ".";
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Every metric Meta rejected at the last sync (for capabilities, whatever its age). */
    static Set<String> rejectedMetrics(Map<String, String> state) {
        String value = state.getOrDefault(STATE_REJECTED_METRICS, "");
        Set<String> result = new LinkedHashSet<>();
        for (String name : value.split(",")) {
            if (!name.isBlank()) {
                result.add(name.trim());
            }
        }
        return result;
    }

    /** Rejected metrics still inside the re-check window; empty once it passed, so all metrics are asked again. */
    static Set<String> recentlyRejected(Map<String, String> state, LocalDate today) {
        String on = state.get(STATE_REJECTED_ON);
        if (on == null || on.isBlank()) {
            return new LinkedHashSet<>();
        }
        try {
            return LocalDate.parse(on).plusDays(REJECTED_RECHECK_DAYS).isAfter(today) ? rejectedMetrics(state)
                    : new LinkedHashSet<>();
        } catch (DateTimeParseException e) {
            return new LinkedHashSet<>();
        }
    }

    @Override
    public CollectionResult collectContentMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        SecretValue token = account.requireCredentials().accessToken();
        String pageId = account.externalAccountId();
        int processed = 0;
        String after = null;
        if (request.cursor() != null) {
            String[] parts = request.cursor().split("\\|", -1);
            processed = Integer.parseInt(parts[0]);
            after = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null;
        }
        LocalDate today = LocalDate.now(clock.withZone(REPORTING_ZONE));
        List<ContentObservation> content = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int calls = 0;
        int pages = 0;
        boolean more = true;
        // Parts of the request Facebook may refuse; once refused they are left out for the rest of this run, and the
        // Page itself stays usable (a refused detail never marks the Page or the sign-in as missing a permission).
        boolean withMetrics = true;
        boolean withComments = true;
        boolean postsRefused = false;
        while (more && pages < Math.max(1, request.pageBudget()) && processed < properties.maxPosts()) {
            int limit = Math.min(POSTS_PAGE_SIZE, properties.maxPosts() - processed);
            GraphDtos.PostList posts = null;
            while (posts == null && !postsRefused) {
                try {
                    calls++;
                    posts = api.posts(pageId, after, limit, withMetrics ? String.join(",", POST_METRICS.keySet()) : null,
                            withComments, token);
                } catch (InsufficientPermissionException e) {
                    if (withComments) {
                        // Graph asks for pages_read_user_content to count comments (code 10): read posts without it.
                        withComments = false;
                        addOnce(warnings, "Facebook refused the posts' comment counts (code " + e.getPlatformErrorCode()
                                + "; it asks for the pages_read_user_content permission); posts are listed without them.");
                    } else {
                        postsRefused = true;
                        addOnce(warnings, "Facebook refused this Page's posts (code " + e.getPlatformErrorCode()
                                + "); the Page's daily analytics are not affected.");
                    }
                } catch (PlatformContractException e) {
                    if (!withMetrics) {
                        throw e;
                    }
                    // A post metric was rejected (Meta retires metrics regularly): keep the post list, report the gap.
                    withMetrics = false;
                    addOnce(warnings, "Facebook rejected the post insights request (code " + e.getPlatformErrorCode()
                            + "); posts are listed without metrics.");
                } catch (RateLimitedException e) {
                    if (content.isEmpty()) {
                        throw e;
                    }
                    // Keep the posts read so far; the next call continues from this page.
                    warnings.add(e.getMessage());
                    break;
                }
            }
            if (posts == null) {
                break;
            }
            if (posts.data() != null) {
                for (GraphDtos.Post post : posts.data()) {
                    content.add(toContent(post, today));
                }
                processed += posts.data().size();
            }
            after = posts.paging() == null || posts.paging().next() == null || posts.paging().cursors() == null
                    ? null : posts.paging().cursors().after();
            more = after != null && posts.data() != null && !posts.data().isEmpty();
            pages++;
        }
        String next = more && processed < properties.maxPosts() ? processed + "|" + after : null;
        return new CollectionResult(List.of(), content, next, calls, calls, warnings);
    }

    /** Follower locations, queried live: Graph metric → breakdown key and title. */
    static final Map<String, String[]> FOLLOWER_LOCATION_METRICS = Map.of(
            "page_follows_country", new String[] {"country", "Countries"},
            "page_follows_city", new String[] {"city", "Cities"});
    static final int AUDIENCE_ROWS = 15;

    /**
     * Followers by country and by city, as Meta returns them for the newest day available. Meta documents these as
     * the replacements of the retired {@code page_fans_country} / {@code page_fans_city} but describes them
     * inconsistently, so a breakdown is used only when Meta returns it as a map of place to count; a rejected metric
     * or any other shape leaves that breakdown out (nothing is estimated). Age and gender are not provided by Meta
     * for Pages any more. Empty when neither breakdown is available.
     */
    @Override
    public Optional<AudienceReport> audience(AccountContext account, LocalDate from, LocalDate to) {
        if (account.accessMode() != AccessMode.AUTHORIZED || !account.grantedScopes().contains(SCOPE_READ_INSIGHTS)) {
            return Optional.empty();
        }
        SecretValue token = account.requireCredentials().accessToken();
        List<AudienceReport.Breakdown> breakdowns = new ArrayList<>();
        for (String metric : List.of("page_follows_country", "page_follows_city")) {
            String[] meta = FOLLOWER_LOCATION_METRICS.get(metric);
            List<AudienceReport.Row> rows = followerLocations(account.externalAccountId(), metric, token);
            if (!rows.isEmpty()) {
                breakdowns.add(new AudienceReport.Breakdown(meta[0], meta[1], "Followers", "COUNT", rows));
            }
        }
        return breakdowns.isEmpty() ? Optional.empty() : Optional.of(new AudienceReport(breakdowns));
    }

    private List<AudienceReport.Row> followerLocations(String pageId, String metric, SecretValue token) {
        GraphDtos.InsightList list;
        try {
            list = api.latestPageInsight(pageId, metric, token);
        } catch (PlatformContractException e) {
            log.info("Facebook rejected {} for a Page ({}); the breakdown is left out", metric, e.getPlatformErrorCode());
            return List.of();
        }
        if (list.data() == null) {
            return List.of();
        }
        for (GraphDtos.Insight insight : list.data()) {
            if (!metric.equals(insight.name()) || insight.values() == null) {
                continue;
            }
            // Newest day first; the first value that is a non-empty map of place → count is used.
            for (int i = insight.values().size() - 1; i >= 0; i--) {
                if (insight.values().get(i).value() instanceof Map<?, ?> byPlace && !byPlace.isEmpty()) {
                    List<AudienceReport.Row> rows = new ArrayList<>();
                    byPlace.forEach((place, count) -> {
                        BigDecimal n = numeric(count);
                        String key = String.valueOf(place).trim();
                        if (n != null && !key.isEmpty() && key.length() <= 255) {
                            rows.add(new AudienceReport.Row(key, placeLabel(key), n));
                        }
                    });
                    rows.sort((a, b) -> b.value().compareTo(a.value()));
                    return rows.size() > AUDIENCE_ROWS ? List.copyOf(rows.subList(0, AUDIENCE_ROWS)) : rows;
                }
            }
        }
        return List.of();
    }

    /** Two-letter country codes get their English name; other keys (cities) are shown as Meta names them. */
    static String placeLabel(String key) {
        if (key.length() == 2 && key.chars().allMatch(Character::isLetter)) {
            String name = Locale.of("", key.toUpperCase(Locale.ROOT)).getDisplayCountry(Locale.ENGLISH);
            if (!name.isBlank() && !name.equalsIgnoreCase(key)) {
                return name;
            }
        }
        return key;
    }

    // ---- Data policy (Meta Platform Terms; Page Insights keep two years of data) -------------------------------

    @Override
    public int settlingDays() {
        return 2;
    }

    @Override
    public Duration maxHistory() {
        return Duration.ofDays(730);
    }

    // ---- Meta callbacks ----------------------------------------------------------------------------------------

    @Override
    public Optional<String> verifySignedRequest(String signedRequest) {
        if (!isConfigured() || signedRequest == null) {
            return Optional.empty();
        }
        int dot = signedRequest.indexOf('.');
        if (dot <= 0 || dot == signedRequest.length() - 1 || signedRequest.indexOf('.', dot + 1) >= 0) {
            return Optional.empty();
        }
        String encodedSignature = signedRequest.substring(0, dot);
        String encodedPayload = signedRequest.substring(dot + 1);
        try {
            byte[] signature = Base64.getUrlDecoder().decode(pad(encodedSignature));
            byte[] expected = java.util.HexFormat.of().parseHex(
                    GraphApiClient.hmacSha256Hex(properties.appSecret(), encodedPayload));
            if (!java.security.MessageDigest.isEqual(signature, expected)) {
                return Optional.empty();
            }
            String json = new String(Base64.getUrlDecoder().decode(pad(encodedPayload)), StandardCharsets.UTF_8);
            GraphDtos.SignedRequestPayload payload = jsonMapper.readValue(json, GraphDtos.SignedRequestPayload.class);
            if (payload == null || !"HMAC-SHA256".equalsIgnoreCase(payload.algorithm())
                    || payload.userId() == null || payload.userId().isBlank()) {
                return Optional.empty();
            }
            if (payload.issuedAt() != null
                    && Instant.ofEpochSecond(payload.issuedAt()).isBefore(clock.instant().minus(SIGNED_REQUEST_MAX_AGE))) {
                return Optional.empty();
            }
            return Optional.of(payload.userId());
        } catch (RuntimeException e) {
            log.debug("Rejected malformed Meta signed_request: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new PlatformNotConfiguredException(
                    "Facebook app credentials (FACEBOOK_APP_ID / FACEBOOK_APP_SECRET) are not configured.");
        }
    }

    private static String pad(String base64Url) {
        int remainder = base64Url.length() % 4;
        return remainder == 0 ? base64Url : base64Url + "=".repeat(4 - remainder);
    }

    private DiscoveredAccount toDiscovered(GraphDtos.Page page) {
        Set<String> tasks = page.tasks() == null ? Set.of() : new LinkedHashSet<>(page.tasks());
        boolean eligible = tasks.contains(TASK_ANALYZE);
        return toDiscovered(page, tasks, eligible,
                eligible ? null : "You need the Analyze task on this Page to read its insights.");
    }

    private DiscoveredAccount toDiscovered(GraphDtos.Page page, Set<String> tasks, boolean eligible, String ineligibleReason) {
        String avatar = page.picture() == null || page.picture().data() == null ? null : page.picture().data().url();
        // Counts as Facebook reports them, shown to help choose; absent counts are left out.
        List<DiscoveredAccount.Statistic> statistics = new ArrayList<>();
        if (page.followersCount() != null) {
            statistics.add(new DiscoveredAccount.Statistic("followers", "Followers", page.followersCount()));
        }
        if (page.fanCount() != null) {
            statistics.add(new DiscoveredAccount.Statistic("page_likes", "Page likes", page.fanCount()));
        }
        return new DiscoveredAccount(page.id(), AccountType.FACEBOOK_PAGE, page.name() == null ? page.id() : page.name(),
                page.username(), avatar, null, REPORTING_ZONE.getId(), null, tasks, eligible, ineligibleReason, statistics);
    }

    private record InsightFetch(List<GraphDtos.Insight> insights, int calls) {
    }

    /**
     * Requests the Page metrics not known to be rejected in one call. When Graph refuses that batch, each metric is
     * asked alone so the others still sync:
     * <ul>
     *   <li>code 100 (a metric is retired or not available for the Page): the metric is added to {@code rejected},
     *   so later chunks and syncs leave it out for a week;</li>
     *   <li>a temporary error (code 1/2, HTTP 5xx): seen on 2026-11-26 for one real Page, where {@code page_follows}
     *   always failed with code 2 and took every combined request down with it. A metric that fails alone is skipped
     *   for this run and asked alone in the following chunks ({@code isolated}); the next sync asks for it again.</li>
     * </ul>
     * When nothing at all comes back and the failures were temporary, Facebook is unavailable: the error is thrown so
     * the job retries later, as before.
     */
    private InsightFetch fetchPageInsights(String pageId, LocalDate from, LocalDate to, SecretValue token,
            List<String> warnings, Set<String> rejected, Set<String> isolated) {
        String since = from.toString();
        String until = to.plusDays(1).toString();
        List<String> requested = PAGE_DAILY_METRICS.keySet().stream().filter(m -> !rejected.contains(m)).toList();
        if (requested.isEmpty()) {
            return new InsightFetch(List.of(), 0);
        }
        List<String> combined = requested.stream().filter(m -> !isolated.contains(m)).toList();
        List<String> alone = new ArrayList<>(requested.stream().filter(isolated::contains).toList());
        List<GraphDtos.Insight> insights = new ArrayList<>();
        int calls = 0;
        // Whether Graph answered any request of this chunk (with data or a definite refusal) rather than failing.
        boolean anyAnswered = false;
        PlatformUnavailableException temporary = null;
        if (!combined.isEmpty()) {
            calls++;
            try {
                GraphDtos.InsightList list = api.pageInsights(pageId, String.join(",", combined), since, until, token);
                anyAnswered = true;
                if (list.data() != null) {
                    insights.addAll(list.data());
                }
            } catch (PlatformContractException e) {
                if (e.getPlatformErrorCode() == null || !e.getPlatformErrorCode().startsWith("100")) {
                    throw e;
                }
                anyAnswered = true;
                alone.addAll(0, combined);
            } catch (PlatformUnavailableException e) {
                temporary = e;
                alone.addAll(0, combined);
            }
        }
        for (String metric : alone) {
            calls++;
            try {
                GraphDtos.InsightList list = api.pageInsights(pageId, metric, since, until, token);
                anyAnswered = true;
                if (list.data() != null) {
                    insights.addAll(list.data());
                }
            } catch (PlatformContractException e) {
                anyAnswered = true;
                rejected.add(metric);
                addOnce(warnings, "Facebook no longer provides " + metric + " for this Page; it was skipped.");
            } catch (PlatformUnavailableException e) {
                temporary = e;
                isolated.add(metric);
                addOnce(warnings, "Facebook returned a temporary error for " + metric + " for this Page; it was skipped "
                        + "for now and is asked for again at the next sync.");
            }
        }
        if (!anyAnswered && temporary != null) {
            throw temporary;
        }
        return new InsightFetch(insights, calls);
    }

    private static void addOnce(List<String> warnings, String warning) {
        if (!warnings.contains(warning)) {
            warnings.add(warning);
        }
    }

    /**
     * One value per Pacific day and metric. The reactions total also yields one row per reaction type (Meta's own
     * type names); video view time is converted from milliseconds to seconds; {@code page_follows} becomes the
     * Followers count of each past day.
     */
    private List<MetricObservation> parseDaily(List<GraphDtos.Insight> insights, LocalDate from, LocalDate to,
            LocalDate today) {
        List<MetricObservation> result = new ArrayList<>();
        for (GraphDtos.Insight insight : insights) {
            String code = PAGE_DAILY_METRICS.get(insight.name());
            if (code == null || insight.values() == null || (insight.period() != null && !"day".equals(insight.period()))) {
                continue;
            }
            for (GraphDtos.InsightValue value : insight.values()) {
                LocalDate day = dayEndingAt(value.endTime());
                if (day == null || day.isBefore(from) || day.isAfter(to)) {
                    continue;
                }
                BigDecimal number = numeric(value.value());
                if (number == null) {
                    continue;
                }
                if (FOLLOWS_HISTORY_METRIC.equals(insight.name())) {
                    // A count at the end of a past day; today's count comes from the Page's followers_count field.
                    if (day.isBefore(today)) {
                        result.add(MetricObservation.snapshot(code, day, number, AccessMode.AUTHORIZED, Set.of()));
                    }
                    continue;
                }
                if (VIDEO_VIEW_TIME_METRIC.equals(insight.name())) {
                    number = number.divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP);
                }
                result.add(MetricObservation.daily(code, day, number, AccessMode.AUTHORIZED));
                if (REACTIONS_METRIC.equals(insight.name()) && value.value() instanceof Map<?, ?> byType) {
                    byType.forEach((type, count) -> {
                        BigDecimal n = numeric(count);
                        String name = String.valueOf(type);
                        if (n != null && name.matches("[A-Za-z_]{1,64}")) {
                            result.add(new MetricObservation(REACTIONS_BY_TYPE, PeriodType.DAY, day, day,
                                    REACTION_TYPE_KEY, name.toLowerCase(Locale.ROOT), n, AccessMode.AUTHORIZED, Set.of()));
                        }
                    });
                }
            }
        }
        return result;
    }

    private ContentObservation toContent(GraphDtos.Post post, LocalDate today) {
        List<MetricObservation> metrics = new ArrayList<>();
        if (post.insights() != null && post.insights().data() != null) {
            for (GraphDtos.Insight insight : post.insights().data()) {
                String code = POST_METRICS.get(insight.name());
                if (code == null || insight.values() == null || insight.values().isEmpty()) {
                    continue;
                }
                BigDecimal number = numeric(insight.values().getFirst().value());
                if (number != null) {
                    metrics.add(MetricObservation.snapshot(code, today, number, AccessMode.AUTHORIZED, Set.of()));
                }
            }
        }
        // Comment and share counts are post fields (Meta has no page-level daily metric for them).
        if (post.comments() != null && post.comments().summary() != null && post.comments().summary().totalCount() != null) {
            metrics.add(MetricObservation.snapshot("facebook.post.comments", today,
                    BigDecimal.valueOf(post.comments().summary().totalCount()), AccessMode.AUTHORIZED, Set.of()));
        }
        metrics.add(MetricObservation.snapshot("facebook.post.shares", today,
                BigDecimal.valueOf(post.shares() == null || post.shares().count() == null ? 0 : post.shares().count()),
                AccessMode.AUTHORIZED, Set.of()));
        String title = post.message();
        if (title != null && title.length() > MAX_TITLE_LENGTH) {
            title = title.substring(0, MAX_TITLE_LENGTH - 1) + "…";
        }
        return new ContentObservation(post.id(), ContentType.POST, title, post.permalinkUrl(), post.fullPicture(),
                parseInstant(post.createdTime()), metrics);
    }

    /** Graph daily values carry the end of the day (next midnight Pacific); the value belongs to the day before. */
    static LocalDate dayEndingAt(String endTime) {
        Instant end = parseInstant(endTime);
        return end == null ? null : end.atZone(REPORTING_ZONE).toLocalDate().minusDays(1);
    }

    static Instant parseInstant(String graphTime) {
        if (graphTime == null || graphTime.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(graphTime, GRAPH_TIME).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(graphTime).toInstant();
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
    }

    /** Numbers are used as-is; breakdown objects (e.g. reactions by type) are summed; anything else is skipped. */
    static BigDecimal numeric(Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (value instanceof Map<?, ?> map && !map.isEmpty()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (Object part : map.values()) {
                BigDecimal n = numeric(part);
                if (n == null) {
                    return null;
                }
                sum = sum.add(n);
            }
            return sum;
        }
        return null;
    }

    private static Map<String, String> orderedMap(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}
