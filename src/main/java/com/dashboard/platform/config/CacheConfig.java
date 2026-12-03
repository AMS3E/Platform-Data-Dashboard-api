package com.dashboard.platform.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;

/**
 * Caching of live platform queries (range totals, audience). {@code spring.cache.type} selects in-process Caffeine
 * (default, single instance) or Redis (shared, used by Docker Compose). Cached values are Serializable records.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching
public class CacheConfig {
}
