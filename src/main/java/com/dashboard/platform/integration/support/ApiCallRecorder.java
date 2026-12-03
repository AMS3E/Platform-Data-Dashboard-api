package com.dashboard.platform.integration.support;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the platform API calls made on the current thread so the sync worker can write them to sync_logs.
 * Only the method, path (never the query string, which can carry API keys) and status are recorded.
 */
public final class ApiCallRecorder {

    public record ApiCall(String method, String path, int status, long durationMs) {
    }

    private static final ThreadLocal<List<ApiCall>> CALLS = new ThreadLocal<>();

    private ApiCallRecorder() {
    }

    public static void begin() {
        CALLS.set(new ArrayList<>());
    }

    public static void record(String method, String path, int status, long durationMs) {
        List<ApiCall> calls = CALLS.get();
        if (calls != null && calls.size() < 500) {
            calls.add(new ApiCall(method, path.length() > 255 ? path.substring(0, 255) : path, status, durationMs));
        }
    }

    /** Returns and clears the calls recorded since {@link #begin()}. */
    public static List<ApiCall> drain() {
        List<ApiCall> calls = CALLS.get();
        CALLS.remove();
        return calls == null ? List.of() : calls;
    }
}
