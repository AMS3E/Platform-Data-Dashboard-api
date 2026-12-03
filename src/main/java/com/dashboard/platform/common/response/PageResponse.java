package com.dashboard.platform.common.response;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/** Standard paged list envelope: {@code { "items": [...], "page": {...} }}. */
public record PageResponse<T>(List<T> items, PageMeta page) {

    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(),
                new PageMeta(page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages()));
    }

    public static <T> PageResponse<T> of(Page<T> page) {
        return from(page, Function.identity());
    }
}
