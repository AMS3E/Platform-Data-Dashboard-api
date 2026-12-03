package com.dashboard.platform.integration.youtube.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** YouTube Reporting API v1 jobs.list result (and a created job). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record YouTubeReportingJobList(List<Job> jobs, String nextPageToken) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Job(String id, String reportTypeId, String name, String createTime, Boolean systemManaged) {
    }
}
