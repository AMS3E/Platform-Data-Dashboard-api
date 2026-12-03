package com.dashboard.platform.integration.youtube.service.impl;

import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.youtube.client.YouTubeApiClient;
import com.dashboard.platform.integration.youtube.config.YouTubeProperties;
import com.dashboard.platform.integration.youtube.dto.YouTubeChannelListResponse;
import com.dashboard.platform.integration.youtube.service.YouTubePublicDataService;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Resolves a public channel from an @handle, channel id or channel URL using the API key. */
@Service
@RequiredArgsConstructor
public class YouTubePublicDataServiceImpl implements YouTubePublicDataService {

    private static final Pattern CHANNEL_ID = Pattern.compile("UC[A-Za-z0-9_-]{22}");
    private static final Pattern CHANNEL_URL = Pattern.compile("youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})");
    private static final Pattern HANDLE_URL = Pattern.compile("youtube\\.com/(@[A-Za-z0-9._-]{3,100})");
    private static final Pattern HANDLE = Pattern.compile("@?[A-Za-z0-9._-]{3,100}");
    /** Older custom addresses (youtube.com/c/NAME, /user/NAME); YouTube turned most of them into the handle @NAME. */
    private static final Pattern CUSTOM_URL = Pattern.compile("youtube\\.com/(?:c|user)/([A-Za-z0-9._-]{3,100})");

    private final YouTubeApiClient api;
    private final YouTubeProperties properties;

    @Override
    public PlatformCode platform() {
        return PlatformCode.YOUTUBE;
    }

    @Override
    public boolean isConfigured() {
        return properties.hasApiKey();
    }

    @Override
    public DiscoveredAccount resolve(String handleOrId) {
        if (!properties.hasApiKey()) {
            throw new PlatformNotConfiguredException("YouTube API key (YOUTUBE_API_KEY) is not configured.");
        }
        String input = handleOrId.trim();
        YouTubeChannelListResponse response;
        Matcher channelUrl = CHANNEL_URL.matcher(input);
        Matcher handleUrl = HANDLE_URL.matcher(input);
        Matcher customUrl = CUSTOM_URL.matcher(input);
        if (channelUrl.find()) {
            response = api.channelsById(channelUrl.group(1), null);
        } else if (handleUrl.find()) {
            response = api.channelsByHandle(handleUrl.group(1));
        } else if (customUrl.find()) {
            response = api.channelsByHandle("@" + customUrl.group(1));
        } else if (CHANNEL_ID.matcher(input).matches()) {
            response = api.channelsById(input, null);
        } else if (HANDLE.matcher(input).matches()) {
            response = api.channelsByHandle(input.startsWith("@") ? input : "@" + input);
        } else {
            throw new BadRequestException("invalid-channel", "Enter a YouTube @handle, channel id or channel URL.");
        }
        if (response.items() == null || response.items().isEmpty()) {
            throw new BadRequestException("channel-not-found", "No public YouTube channel matches '" + input
                    + "'. Try the @handle or the channel URL from the channel's page.");
        }
        YouTubeChannelListResponse.Channel channel = response.items().getFirst();
        YouTubeChannelListResponse.Snippet snippet = channel.snippet();
        return new DiscoveredAccount(channel.id(), AccountType.YOUTUBE_CHANNEL,
                snippet == null ? channel.id() : snippet.title(), snippet == null ? null : snippet.customUrl(),
                snippet == null || snippet.thumbnails() == null ? null : snippet.thumbnails().bestUrl(), null,
                YouTubeIntegrationServiceImpl.REPORTING_ZONE.getId(), null, Set.of(), true, null);
    }
}
