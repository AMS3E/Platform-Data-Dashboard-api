package com.dashboard.platform.oauth.service;

import java.net.URI;

/**
 * Checks, before a sign-in starts, that a redirect URI on another host (a tunnel such as a Cloudflare quick tunnel or
 * ngrok) still reaches this dashboard. A stopped tunnel would otherwise leave the owner on a browser error page after
 * approving on the platform's site.
 */
public interface CallbackRelayProbe {

    /**
     * True when a request to {@code redirectUri} comes back from this dashboard's callback relay, a 303 to
     * {@code publicBaseUrl} + the same callback path. False for an unknown host, a timeout, the tunnel provider's own
     * error page, or anything else. Always true when probing is switched off ({@code pdd.oauth.relay-probe}).
     */
    boolean reachesThisDashboard(URI redirectUri, URI publicBaseUrl);
}
