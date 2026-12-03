package com.dashboard.platform.common.response;

import java.util.List;

/** Non-paged list envelope: {@code { "items": [...] }}. */
public record ItemsResponse<T>(List<T> items) {
}
