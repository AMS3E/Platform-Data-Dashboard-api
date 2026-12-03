package com.dashboard.platform.common.util;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Client details recorded with sessions and audit entries. With {@code server.forward-headers-strategy=framework}
 * the remote address already reflects the original client behind a trusted reverse proxy.
 */
public record ClientInfo(String ipAddress, String userAgent) {

    private static final int MAX_USER_AGENT = 512;

    public static ClientInfo from(HttpServletRequest request) {
        if (request == null) {
            return new ClientInfo(null, null);
        }
        String userAgent = request.getHeader("User-Agent");
        if (userAgent != null && userAgent.length() > MAX_USER_AGENT) {
            userAgent = userAgent.substring(0, MAX_USER_AGENT);
        }
        String ip = request.getRemoteAddr();
        if (ip != null && ip.length() > 45) {
            ip = ip.substring(0, 45);
        }
        return new ClientInfo(ip, userAgent);
    }
}
