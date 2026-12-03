package com.dashboard.platform.integration.youtube.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** YouTube Reporting API v1 jobs.reports.list result: one generated report file per data day. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record YouTubeReportList(List<Report> reports, String nextPageToken) {

    /** Times are RFC 3339 (e.g. 2026-11-14T08:00:00Z); startTime is the first instant of the day the file covers. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Report(String id, String jobId, String startTime, String endTime, String createTime,
            String downloadUrl) {
    }
}
