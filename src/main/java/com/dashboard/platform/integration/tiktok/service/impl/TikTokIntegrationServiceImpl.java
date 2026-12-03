package com.dashboard.platform.integration.tiktok.service.impl;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.config.AppProperties;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.AccountProfile;
import com.dashboard.platform.integration.spi.AuthorizationCallback;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import com.dashboard.platform.integration.spi.CollectionRequest;
import com.dashboard.platform.integration.spi.CollectionResult;
import com.dashboard.platform.integration.spi.ContentAttributes;
import com.dashboard.platform.integration.spi.ContentObservation;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.MetricCapability;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.integration.support.Pkce;
import com.dashboard.platform.integration.tiktok.client.TikTokApiClient;
import com.dashboard.platform.integration.tiktok.config.TikTokProperties;
import com.dashboard.platform.integration.tiktok.dto.TikTokDtos;
import com.dashboard.platform.integration.tiktok.service.TikTokIntegrationService;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * TikTok through Login Kit for Web and the Display API (v2). The Display API returns current totals only, so:
 * <ul>
 * <li>every account sync stores today's (UTC) snapshot of followers, following, total likes and public videos, and
 * refreshes the newest videos (their cover URLs expire after 6 hours);</li>
 * <li>every content refresh reads the whole public video list, stores each video's lifetime counts and, when the list
 * was read completely, the summed views of the public videos;</li>
 * <li>daily likes and video views are <em>measured by the dashboard</em>: the change between the newest snapshot of a
 * day and the newest snapshot of the day before, only when both days have one (never interpolated).</li>
 * </ul>
 * There is no history from before the first sync.
 */
@Slf4j
@Service
public class TikTokIntegrationServiceImpl implements TikTokIntegrationService {

    /** TikTok counts are read "now"; the dashboard keeps them by UTC day, like TikTok's own reports. */
    static final ZoneOffset REPORTING_ZONE = ZoneOffset.UTC;
    /** The IANA name stored on the account ({@code ZoneOffset.UTC.getId()} is "Z", which browsers' Intl rejects). */
    static final String REPORTING_ZONE_NAME = "UTC";
    static final String FOLLOWERS = "tiktok.followers";
    static final String FOLLOWING = "tiktok.following";
    static final String TOTAL_LIKES = "tiktok.total_likes";
    static final String PUBLIC_VIDEOS = "tiktok.public_videos";
    static final String TOTAL_VIDEO_VIEWS = "tiktok.total_video_views";
    /** Likes + comments + shares of all public videos, summed by the dashboard when the whole list was read. */
    static final String TOTAL_ENGAGEMENTS = "tiktok.total_engagements";
    /** Measured daily change of {@link #TOTAL_LIKES}. */
    static final String LIKES = "tiktok.likes";
    /** Measured daily change of {@link #TOTAL_VIDEO_VIEWS}. */
    static final String VIDEO_VIEWS = "tiktok.video_views";
    static final List<String> VIDEO_METRICS = List.of("tiktok.video.views", "tiktok.video.likes",
            "tiktok.video.comments", "tiktok.video.shares");

    static final List<String> BASIC_FIELDS = List.of("open_id", "union_id", "avatar_url", "avatar_url_100",
            "display_name");
    static final List<String> PROFILE_FIELDS = List.of("username", "is_verified", "profile_deep_link",
            "bio_description");
    static final List<String> STATS_FIELDS = List.of("follower_count", "following_count", "likes_count", "video_count");
    static final List<String> VIDEO_FIELDS = List.of("id", "create_time", "cover_image_url", "share_url",
            "video_description", "title", "duration", "view_count", "like_count", "comment_count", "share_count");

    /** State: newest snapshot of a gauge ("day|value") and the newest snapshot of the day before it. */
    static final String STATE_LAST = "tiktok.last.";
    static final String STATE_PREVIOUS = "tiktok.previous.";
    private static final int MAX_TITLE_LENGTH = 1000;
    private static final String STATS_REASON = "The TikTok account did not grant user.info.stats (followers, likes and "
            + "video counts). Reconnect and allow it.";
    private static final String VIDEO_REASON = "The TikTok account did not grant video.list (its public videos). "
            + "Reconnect and allow it.";

    private final TikTokProperties properties;
    private final TikTokApiClient api;
    private final AppProperties appProperties;
    private final Clock clock;

    public TikTokIntegrationServiceImpl(TikTokProperties properties, TikTokApiClient api, AppProperties appProperties,
            Clock clock) {
        this.properties = properties;
        this.api = api;
        this.appProperties = appProperties;
        this.clock = clock;
    }

    @Override
    public PlatformCode platform() {
        return PlatformCode.TIKTOK;
    }

    @Override
    public boolean isConfigured() {
        return properties.isConfigured();
    }

    // ---- OAuth (Login Kit for Web) -----------------------------------------------------------------------------

    /**
     * {@code disable_auto_auth=1}: TikTok always shows its consent page instead of silently authorizing the TikTok
     * account already signed in in this browser, so the owner sees which account they are adding.
     *
     * <p>PKCE is always sent. TikTok requires it for desktop apps and for a {@code localhost} redirect URI (its page
     * answers {@code error_type=code_challenge} without it, checked live on 2026-11-30). A web app may ignore it, as
     * OAuth servers must ignore parameters they do not use.
     */
    @Override
    public URI authorizationUrl(AuthorizationRequest request) {
        requireConfigured();
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(properties.authorizeUrl())
                .queryParam("client_key", properties.clientKey())
                .queryParam("scope", String.join(",", request.scopes()))
                .queryParam("response_type", "code")
                .queryParam("redirect_uri", request.redirectUri().toString())
                .queryParam("state", request.state())
                .queryParam("disable_auto_auth", 1);
        if (request.codeChallenge() != null) {
            builder.queryParam("code_challenge", request.codeChallenge()).queryParam("code_challenge_method", "S256");
        }
        return builder.encode().build().toUri();
    }

    @Override
    public TokenSet exchangeCode(AuthorizationCallback callback) {
        requireConfigured();
        TikTokDtos.Token token = api.exchangeCode(callback.code(), callback.redirectUri().toString(),
                callback.codeVerifier());
        if (token.openId() == null || token.openId().isBlank()) {
            throw new PlatformContractException("TikTok did not return the account's open_id.", null, null);
        }
        TokenSet tokens = toTokenSet(token, null, callback.grantedScopes());
        String name = null;
        try {
            TikTokDtos.User user = api.userInfo(profileFields(tokens.grantedScopes(), false), tokens.accessToken());
            name = displayName(user, null);
        } catch (RuntimeException e) {
            log.debug("TikTok profile lookup after authorization failed: {}", e.getClass().getSimpleName());
        }
        return tokens.withIdentity(token.openId(), name);
    }

    @Override
    public Optional<TokenSet> refresh(TokenSet current) {
        if (current.refreshToken() == null) {
            return Optional.empty();
        }
        if (current.refreshExpiresAt() != null && !current.refreshExpiresAt().isAfter(clock.instant())) {
            throw new TokenInvalidException("The TikTok sign-in has ended (its refresh token expired). Reconnect the "
                    + "TikTok account.", false);
        }
        TikTokDtos.Token token = api.refresh(current.refreshToken());
        return Optional.of(toTokenSet(token, current, null)
                .withIdentity(current.externalUserId(), current.externalUserName()));
    }

    @Override
    public void revoke(TokenSet tokens) {
        if (tokens == null || tokens.accessToken() == null || !isConfigured()) {
            return;
        }
        try {
            api.revoke(tokens.accessToken());
        } catch (RuntimeException e) {
            log.warn("TikTok token revocation failed: {}", e.getClass().getSimpleName());
        }
    }

    @Override
    public boolean supportsPkce() {
        return true;
    }

    /** TikTok expects the hex SHA-256 of the verifier, not RFC 7636's base64url. */
    @Override
    public String codeChallenge(String verifier) {
        return Pkce.hexS256Challenge(verifier);
    }

    @Override
    public Set<String> requestedScopes() {
        return new LinkedHashSet<>(properties.scopes());
    }

    @Override
    public Set<String> requiredScopes() {
        return new LinkedHashSet<>(properties.requiredScopes());
    }

    /** TIKTOK_REDIRECT_URI (an https tunnel or the public domain), or PUBLIC_BASE_URL + the callback path. */
    @Override
    public Optional<URI> configuredRedirectUri() {
        return Optional.of(properties.verifyRedirectUri(appProperties.publicBaseUrl()));
    }

    @Override
    public Optional<String> setupIssue() {
        if (!isConfigured()) {
            return Optional.empty();
        }
        URI redirect = properties.verifyRedirectUri(appProperties.publicBaseUrl());
        String tunnelHint = " Start the quick tunnel (docker compose --profile quick-tunnel up -d quick-tunnel) and set "
                + "TIKTOK_REDIRECT_URI to its https://<random>.trycloudflare.com address + " + TikTokProperties.CALLBACK_PATH
                + ", or use an ngrok domain, then register the same URI under Login Kit > Web.";
        if (!"https".equalsIgnoreCase(redirect.getScheme())) {
            return Optional.of("TikTok accepts only https:// redirect URIs, and this server would send " + redirect
                    + "." + tunnelHint + " In production, serve the dashboard on https.");
        }
        if (isLoopback(redirect.getHost())) {
            // TikTok's portal refuses to save it ("localhost is not supported", seen 2026-11-30), and TikTok answers the
            // sign-in with "client_key" because the unsaved Login Kit configuration never takes effect.
            return Optional.of("TikTok's developer portal does not accept a localhost redirect URI (" + redirect
                    + ")." + tunnelHint);
        }
        return Optional.empty();
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.endsWith(".localhost") || h.startsWith("127.") || h.equals("[::1]")
                || h.equals("::1");
    }

    // ---- Discovery: one sign-in is exactly one TikTok account ---------------------------------------------------

    @Override
    public List<DiscoveredAccount> discover(TokenSet connectionTokens) {
        Set<String> scopes = connectionTokens.grantedScopes();
        TikTokDtos.User user = api.userInfo(profileFields(scopes, true), connectionTokens.accessToken());
        String openId = user.openId() != null ? user.openId() : connectionTokens.externalUserId();
        List<DiscoveredAccount.Statistic> statistics = new ArrayList<>();
        if (user.followerCount() != null) {
            statistics.add(new DiscoveredAccount.Statistic("followers", "Followers", user.followerCount()));
        }
        if (user.likesCount() != null) {
            statistics.add(new DiscoveredAccount.Statistic("likes", "Likes", user.likesCount()));
        }
        if (user.videoCount() != null) {
            statistics.add(new DiscoveredAccount.Statistic("videos", "Public videos", user.videoCount()));
        }
        return List.of(new DiscoveredAccount(openId, AccountType.TIKTOK_ACCOUNT, displayName(user, openId),
                handle(user), avatar(user), null, REPORTING_ZONE_NAME, null, scopes, true, null, statistics));
    }

    // ---- Collection --------------------------------------------------------------------------------------------

    @Override
    public List<MetricCapability> capabilities(AccountContext account) {
        boolean stats = account.grantedScopes().contains(TikTokProperties.SCOPE_STATS);
        boolean videos = account.grantedScopes().contains(TikTokProperties.SCOPE_VIDEO_LIST);
        List<MetricCapability> result = new ArrayList<>();
        for (String code : List.of(FOLLOWERS, FOLLOWING, TOTAL_LIKES, PUBLIC_VIDEOS, LIKES)) {
            result.add(new MetricCapability(code, stats, STATS_REASON));
        }
        result.add(new MetricCapability(TOTAL_VIDEO_VIEWS, videos, VIDEO_REASON));
        result.add(new MetricCapability(TOTAL_ENGAGEMENTS, videos, VIDEO_REASON));
        result.add(new MetricCapability(VIDEO_VIEWS, videos, VIDEO_REASON));
        VIDEO_METRICS.forEach(code -> result.add(new MetricCapability(code, videos, VIDEO_REASON)));
        return result;
    }

    /**
     * Today's snapshot of the account's counts (and its current name and avatar), the measured change of total likes
     * since the day before, and the newest page of public videos (fresh covers and counts for the newest videos).
     * TikTok has no history, so the request's range is not used beyond today.
     */
    @Override
    public CollectionResult collectAccountMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        SecretValue token = account.requireCredentials().accessToken();
        Set<String> scopes = account.grantedScopes();
        LocalDate today = today();
        List<MetricObservation> observations = new ArrayList<>();
        Map<String, String> updates = new HashMap<>();
        List<String> warnings = new ArrayList<>();
        int calls = 0;

        TikTokDtos.User user = api.userInfo(profileFields(scopes, true), token);
        calls++;
        if (scopes.contains(TikTokProperties.SCOPE_STATS)) {
            snapshot(observations, FOLLOWERS, user.followerCount(), today);
            snapshot(observations, FOLLOWING, user.followingCount(), today);
            snapshot(observations, PUBLIC_VIDEOS, user.videoCount(), today);
            if (user.likesCount() != null) {
                BigDecimal likes = BigDecimal.valueOf(user.likesCount());
                snapshot(observations, TOTAL_LIKES, user.likesCount(), today);
                measureDailyChange(TOTAL_LIKES, LIKES, today, likes, request.state(), observations, updates);
            }
        } else {
            warnings.add("Followers, likes and video counts need the user.info.stats permission.");
        }

        List<ContentObservation> content = new ArrayList<>();
        if (scopes.contains(TikTokProperties.SCOPE_VIDEO_LIST)) {
            TikTokDtos.VideoPage newest = api.videos(VIDEO_FIELDS, null, TikTokApiClient.MAX_PAGE_SIZE, token);
            calls++;
            videos(newest).forEach(v -> content.add(toContent(v, today)));
        }
        AccountProfile profile = new AccountProfile(displayName(user, null), handle(user), avatar(user),
                user.bioDescription(), null, null);
        return new CollectionResult(observations, content, null, calls, calls, warnings, List.of(), updates)
                .withProfile(profile);
    }

    /**
     * Every public video (20 per request, newest first, resumable through the cursor), up to {@code maxVideos}. When
     * the whole list was read:
     * <ul>
     *   <li>the summed lifetime views of the public videos, with their measured daily change;</li>
     *   <li>the summed engagements (likes + comments + shares) of the public videos;</li>
     *   <li>stored videos TikTok no longer lists (deleted or no longer public) are marked removed.</li>
     * </ul>
     * A sum is recorded only when TikTok returned that count for every video: an unknown count is never taken as 0.
     * Cursor: {@code <videos read>|<TikTok cursor>|<views summed so far>|<engagements summed so far>}.
     */
    @Override
    public CollectionResult collectContentMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        if (!account.grantedScopes().contains(TikTokProperties.SCOPE_VIDEO_LIST)) {
            return new CollectionResult(List.of(), List.of(), null, 0, 0,
                    List.of("Public videos need the video.list permission."));
        }
        SecretValue token = account.requireCredentials().accessToken();
        ContentCursor position = ContentCursor.parse(request.cursor());
        LocalDate today = today();
        List<ContentObservation> content = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>(request.collectedContentIds());
        int read = position.read();
        long viewSum = position.viewSum();
        boolean viewsComplete = position.viewsComplete();
        long engagementSum = position.engagementSum();
        boolean engagementsComplete = position.engagementsComplete();
        Long cursor = position.cursor();
        int calls = 0;
        int pages = 0;
        boolean more = true;
        while (more && pages < Math.max(1, request.pageBudget()) && read < properties.maxVideos()) {
            int count = Math.min(TikTokApiClient.MAX_PAGE_SIZE, properties.maxVideos() - read);
            TikTokDtos.VideoPage page = api.videos(VIDEO_FIELDS, cursor, count, token);
            calls++;
            pages++;
            List<TikTokDtos.Video> videos = videos(page);
            for (TikTokDtos.Video video : videos) {
                content.add(toContent(video, today));
                seen.add(video.id());
                if (video.viewCount() == null) {
                    viewsComplete = false;
                } else {
                    viewSum += video.viewCount();
                }
                if (video.likeCount() == null || video.commentCount() == null || video.shareCount() == null) {
                    engagementsComplete = false;
                } else {
                    engagementSum += video.likeCount() + video.commentCount() + video.shareCount();
                }
            }
            read += videos.size();
            Long next = page.cursor();
            more = Boolean.TRUE.equals(page.hasMore()) && next != null && !videos.isEmpty() && !next.equals(cursor);
            cursor = next;
        }
        if (more && read < properties.maxVideos()) {
            return new CollectionResult(List.of(), content, new ContentCursor(read, cursor, viewSum, viewsComplete,
                    engagementSum, engagementsComplete).format(), calls, calls, List.of());
        }
        List<String> warnings = new ArrayList<>();
        List<MetricObservation> observations = new ArrayList<>();
        Map<String, String> updates = new HashMap<>();
        List<String> removed = List.of();
        if (more) {
            warnings.add("This TikTok account has more than " + properties.maxVideos() + " public videos; only the "
                    + "newest " + properties.maxVideos() + " are kept, so the total views and engagements of its "
                    + "public videos are not recorded (raise TIKTOK_MAX_VIDEOS).");
        } else {
            removed = request.knownContentIds().stream().filter(id -> !seen.contains(id)).toList();
            if (viewsComplete) {
                BigDecimal total = BigDecimal.valueOf(viewSum);
                observations.add(MetricObservation.snapshot(TOTAL_VIDEO_VIEWS, today, total, AccessMode.AUTHORIZED,
                        Set.of()));
                measureDailyChange(TOTAL_VIDEO_VIEWS, VIDEO_VIEWS, today, total, request.state(), observations, updates);
            } else {
                warnings.add("TikTok did not return view counts for every public video; total views were not recorded.");
            }
            if (engagementsComplete) {
                observations.add(MetricObservation.snapshot(TOTAL_ENGAGEMENTS, today, BigDecimal.valueOf(engagementSum),
                        AccessMode.AUTHORIZED, Set.of()));
            } else {
                warnings.add("TikTok did not return likes, comments and shares for every public video; total "
                        + "engagements were not recorded.");
            }
        }
        return new CollectionResult(observations, content, null, calls, calls, warnings, List.of(), updates, removed);
    }

    /**
     * Records the change of a gauge since the newest snapshot of the previous UTC day as that day's value of
     * {@code flowCode}. Nothing is recorded when the day before has no snapshot (first sync, or a gap): a missing
     * day stays missing instead of being filled in.
     */
    static void measureDailyChange(String gaugeCode, String flowCode, LocalDate today, BigDecimal value,
            Map<String, String> state, List<MetricObservation> observations, Map<String, String> updates) {
        Snapshot last = Snapshot.parse(state.get(STATE_LAST + gaugeCode));
        Snapshot previous = Snapshot.parse(state.get(STATE_PREVIOUS + gaugeCode));
        if (last != null && last.day().isBefore(today)) {
            previous = last;
        } else if (last != null && last.day().isAfter(today)) {
            // The clock went backwards; start measuring again from this snapshot.
            previous = null;
        }
        if (previous != null && previous.day().equals(today.minusDays(1))) {
            observations.add(MetricObservation.daily(flowCode, today, value.subtract(previous.value()),
                    AccessMode.AUTHORIZED));
        }
        updates.put(STATE_LAST + gaugeCode, new Snapshot(today, value).format());
        if (previous != null) {
            updates.put(STATE_PREVIOUS + gaugeCode, previous.format());
        }
    }

    // ---- Data policy -------------------------------------------------------------------------------------------

    /** Today's snapshot is current; today's measured change grows until the UTC day ends. */
    @Override
    public boolean collectsToday() {
        return true;
    }

    /** Only today's measured change is still moving (flagged provisional); earlier days are final. */
    @Override
    public int settlingDays() {
        return 0;
    }

    /** The Display API has no history: a sync can only read today. */
    @Override
    public Duration maxHistory() {
        return Duration.ofDays(1);
    }

    /**
     * Every full refresh saves four counts per public video per day (16,000 rows a day for an account with 4,000
     * videos). Ninety days keep each video's recent growth and the 30-day trend; older days keep only the newest value.
     */
    @Override
    public Optional<Duration> contentHistoryRetention() {
        return Optional.of(CONTENT_HISTORY_RETENTION);
    }

    static final Duration CONTENT_HISTORY_RETENTION = Duration.ofDays(90);

    // ---- helpers -----------------------------------------------------------------------------------------------

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new PlatformNotConfiguredException(
                    "TikTok app credentials (TIKTOK_CLIENT_KEY / TIKTOK_CLIENT_SECRET) are not configured.");
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(REPORTING_ZONE));
    }

    /** Only fields covered by the granted scopes may be asked for; TikTok refuses the request otherwise. */
    static List<String> profileFields(Set<String> scopes, boolean withStats) {
        List<String> fields = new ArrayList<>(BASIC_FIELDS);
        if (scopes.contains(TikTokProperties.SCOPE_PROFILE)) {
            fields.addAll(PROFILE_FIELDS);
        }
        if (withStats && scopes.contains(TikTokProperties.SCOPE_STATS)) {
            fields.addAll(STATS_FIELDS);
        }
        return fields;
    }

    private TokenSet toTokenSet(TikTokDtos.Token token, TokenSet previous, String callbackScopes) {
        Instant now = clock.instant();
        String scopeText = token.scope() != null ? token.scope() : callbackScopes;
        Set<String> scopes = scopeText == null ? (previous == null ? Set.of() : previous.grantedScopes())
                : Arrays.stream(scopeText.split("[,\\s]+")).filter(s -> !s.isBlank()).collect(Collectors.toSet());
        SecretValue refresh = token.refreshToken() != null ? SecretValue.of(token.refreshToken())
                : previous == null ? null : previous.refreshToken();
        Instant refreshExpires = token.refreshExpiresIn() != null ? now.plusSeconds(token.refreshExpiresIn())
                : previous == null ? null : previous.refreshExpiresAt();
        return new TokenSet(SecretValue.of(token.accessToken()), refresh,
                token.expiresIn() == null ? null : now.plusSeconds(token.expiresIn()), refreshExpires, scopes,
                token.openId(), null);
    }

    private static String displayName(TikTokDtos.User user, String fallback) {
        if (user.displayName() != null && !user.displayName().isBlank()) {
            return user.displayName().trim();
        }
        if (user.username() != null && !user.username().isBlank()) {
            return "@" + user.username().trim();
        }
        return fallback;
    }

    private static String handle(TikTokDtos.User user) {
        return user.username() == null || user.username().isBlank() ? null : "@" + user.username().trim();
    }

    private static String avatar(TikTokDtos.User user) {
        return user.avatarUrl100() != null ? user.avatarUrl100() : user.avatarUrl();
    }

    private static List<TikTokDtos.Video> videos(TikTokDtos.VideoPage page) {
        return page == null || page.videos() == null ? List.of()
                : page.videos().stream().filter(v -> v.id() != null && !v.id().isBlank()).toList();
    }

    private static void snapshot(List<MetricObservation> observations, String code, Long value, LocalDate day) {
        if (value != null) {
            observations.add(MetricObservation.snapshot(code, day, BigDecimal.valueOf(value), AccessMode.AUTHORIZED,
                    Set.of()));
        }
    }

    private static ContentObservation toContent(TikTokDtos.Video video, LocalDate today) {
        List<MetricObservation> metrics = new ArrayList<>();
        snapshot(metrics, "tiktok.video.views", video.viewCount(), today);
        snapshot(metrics, "tiktok.video.likes", video.likeCount(), today);
        snapshot(metrics, "tiktok.video.comments", video.commentCount(), today);
        snapshot(metrics, "tiktok.video.shares", video.shareCount(), today);
        String title = video.title() != null && !video.title().isBlank() ? video.title() : video.videoDescription();
        if (title != null && title.length() > MAX_TITLE_LENGTH) {
            title = title.substring(0, MAX_TITLE_LENGTH - 1) + "…";
        }
        ContentAttributes attributes = new ContentAttributes(video.videoDescription(), video.duration(), "public",
                null, null, null, true);
        return new ContentObservation(video.id(), ContentType.VIDEO, title, video.shareUrl(), video.coverImageUrl(),
                video.createTime() == null ? null : Instant.ofEpochSecond(video.createTime()), metrics, attributes);
    }

    /** A gauge value on a UTC day, stored as {@code yyyy-MM-dd|value}. */
    record Snapshot(LocalDate day, BigDecimal value) {

        static Snapshot parse(String text) {
            if (text == null) {
                return null;
            }
            int bar = text.indexOf('|');
            if (bar <= 0) {
                return null;
            }
            try {
                return new Snapshot(LocalDate.parse(text.substring(0, bar)), new BigDecimal(text.substring(bar + 1)));
            } catch (DateTimeParseException | NumberFormatException e) {
                return null;
            }
        }

        String format() {
            return day + "|" + value.toPlainString();
        }
    }

    /** Position in the video list across collection calls, with the sums so far. */
    record ContentCursor(int read, Long cursor, long viewSum, boolean viewsComplete, long engagementSum,
            boolean engagementsComplete) {

        static ContentCursor parse(String text) {
            if (text == null || text.isBlank()) {
                return new ContentCursor(0, null, 0, true, 0, true);
            }
            String[] parts = text.split("\\|", -1);
            try {
                int read = Integer.parseInt(parts[0]);
                Long cursor = parts.length > 1 && !parts[1].isEmpty() ? Long.valueOf(parts[1]) : null;
                boolean views = parts.length > 2 && !parts[2].isEmpty();
                // A cursor written before engagements were summed (three fields) has no engagement sum: incomplete.
                boolean engagements = parts.length > 3 && !parts[3].isEmpty();
                return new ContentCursor(read, cursor, views ? Long.parseLong(parts[2]) : 0, views,
                        engagements ? Long.parseLong(parts[3]) : 0, engagements);
            } catch (NumberFormatException e) {
                return new ContentCursor(0, null, 0, true, 0, true);
            }
        }

        /** An unknown count marks its sum incomplete (an empty field). */
        String format() {
            return read + "|" + (cursor == null ? "" : cursor) + "|" + (viewsComplete ? String.valueOf(viewSum) : "")
                    + "|" + (engagementsComplete ? String.valueOf(engagementSum) : "");
        }
    }
}
