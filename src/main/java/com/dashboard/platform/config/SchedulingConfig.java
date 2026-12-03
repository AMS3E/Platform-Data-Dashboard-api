package com.dashboard.platform.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background synchronisation and maintenance (disable with pdd.sync.enabled=false, e.g. in tests). */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "pdd.sync", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
