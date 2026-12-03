package com.dashboard.platform.integration.youtube.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** YouTube Analytics API v2 reports.query result table. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record YouTubeAnalyticsReport(List<ColumnHeader> columnHeaders, List<List<Object>> rows) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ColumnHeader(String name, String columnType, String dataType) {
    }

    public int columnIndex(String name) {
        if (columnHeaders == null) {
            return -1;
        }
        for (int i = 0; i < columnHeaders.size(); i++) {
            if (name.equals(columnHeaders.get(i).name())) {
                return i;
            }
        }
        return -1;
    }
}
