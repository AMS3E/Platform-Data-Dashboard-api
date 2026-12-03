package com.dashboard.platform.security;

import com.dashboard.platform.common.exception.TooManyRequestsException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Fixed-window, per-IP rate limiting for the unauthenticated authentication endpoints.
 * In-memory per instance; a shared store (Redis) is only warranted once several instances run.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private record Limit(int permits, Duration window) {
    }

    private static final class Window {
        private long startMillis;
        private int count;

        private Window(long startMillis) {
            this.startMillis = startMillis;
        }
    }

    private final Map<String, Limit> limits;
    private final Cache<String, Window> windows;
    private final HandlerExceptionResolver resolver;
    private final Clock clock;

    public RateLimitFilter(RateLimitProperties properties, HandlerExceptionResolver resolver, Clock clock) {
        this.limits = Map.of(
                "/api/auth/login", new Limit(properties.loginPerMinute(), Duration.ofMinutes(1)),
                "/api/auth/register", new Limit(properties.registerPerHour(), Duration.ofHours(1)),
                "/api/auth/refresh", new Limit(properties.refreshPerMinute(), Duration.ofMinutes(1)));
        this.windows = Caffeine.newBuilder().expireAfterAccess(Duration.ofHours(2)).maximumSize(100_000).build();
        this.resolver = resolver;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod()) || !limits.containsKey(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        Limit limit = limits.get(path);
        long now = clock.millis();
        String key = path + '|' + request.getRemoteAddr();
        Window window = windows.asMap().compute(key, (k, existing) -> {
            Window w = existing;
            if (w == null || now - w.startMillis >= limit.window().toMillis()) {
                w = new Window(now);
            }
            w.count++;
            return w;
        });
        if (window.count > limit.permits()) {
            Duration retryAfter = Duration.ofMillis(Math.max(1000, limit.window().toMillis() - (now - window.startMillis)));
            resolver.resolveException(request, response, null, new TooManyRequestsException(retryAfter));
            return;
        }
        chain.doFilter(request, response);
    }
}
