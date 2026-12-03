package com.dashboard.platform.ga4report.dto.request;

import com.dashboard.platform.ga4report.dto.Ga4FilterOperator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * A dimension filter: the field's value matches (or, with {@code exclude}, does not match) the given value(s),
 * case-insensitively. IN_LIST takes up to 50 values; the other operators use the first value. {@code exclude}
 * may be left out (false). With {@code alsoFields}, a row matches when any of the fields matches (a search for an id
 * in page titles also looks in the page paths).
 */
public record Ga4ReportFilter(
        @NotBlank @Size(max = 100) String field,
        @NotNull Ga4FilterOperator operator,
        @NotEmpty @Size(max = 50) List<@NotNull @Size(max = 500) String> values,
        Boolean exclude,
        @Size(max = 3) List<@NotBlank @Size(max = 100) String> alsoFields) {

    public Ga4ReportFilter(String field, Ga4FilterOperator operator, List<String> values, Boolean exclude) {
        this(field, operator, values, exclude, null);
    }

    /** The field and its alternatives, each once. */
    public List<String> fields() {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        all.add(field);
        if (alsoFields != null) {
            all.addAll(alsoFields);
        }
        return List.copyOf(all);
    }

    /** Whether matching rows are left out (optional in requests; false when not given). */
    public boolean excluded() {
        return Boolean.TRUE.equals(exclude);
    }
}
