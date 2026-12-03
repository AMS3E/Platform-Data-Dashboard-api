package com.dashboard.platform.integration.spi;

/** Resolves an account from public data without owner authorization (YouTube only). */
public interface PublicAccountResolver extends PlatformComponent {

    /** Accepts an {@code @handle}, a channel id or a channel URL. */
    DiscoveredAccount resolve(String handleOrId);
}
