package com.dashboard.platform.integration.spi;

import com.dashboard.platform.common.domain.PlatformCode;

/** Every platform integration declares which platform it serves and whether its credentials are configured. */
public interface PlatformComponent {

    PlatformCode platform();

    /** True when the server has the client credentials / API keys this integration needs. */
    boolean isConfigured();
}
