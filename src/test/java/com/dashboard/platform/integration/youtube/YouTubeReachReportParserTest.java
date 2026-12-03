package com.dashboard.platform.integration.youtube;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.integration.youtube.config.YouTubeProperties.CtrScale;
import com.dashboard.platform.integration.youtube.support.YouTubeReachReportParser;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class YouTubeReachReportParserTest {

    static final String HEADER = "date,channel_id,video_id,video_thumbnail_impressions,video_thumbnail_impressions_ctr\n";

    @Test
    void percentagesAreDetectedAndTurnedIntoFractions() {
        YouTubeReachReportParser.Result result = YouTubeReachReportParser.parse(HEADER
                + "20261114,UC1,vidA,1000,4.5\n20261114,UC1,vidB,200,0.8\n", CtrScale.AUTO);

        assertThat(result.percentScale()).isTrue();
        assertThat(result.rows()).hasSize(2);
        assertThat(result.rows().getFirst().date()).isEqualTo(LocalDate.of(2026, 11, 14));
        assertThat(result.rows().getFirst().videoId()).isEqualTo("vidA");
        assertThat(result.rows().getFirst().impressions()).isEqualByComparingTo("1000");
        assertThat(result.rows().getFirst().ctr()).isEqualByComparingTo("0.045");
        assertThat(result.rows().get(1).ctr()).isEqualByComparingTo("0.008");
    }

    @Test
    void fractionsStayFractionsAndAConfiguredScaleWins() {
        String csv = HEADER + "20261114,UC1,vidA,1000,0.045\n";
        assertThat(YouTubeReachReportParser.parse(csv, CtrScale.AUTO).rows().getFirst().ctr()).isEqualByComparingTo("0.045");
        assertThat(YouTubeReachReportParser.parse(csv, CtrScale.RATIO).rows().getFirst().ctr()).isEqualByComparingTo("0.045");
        assertThat(YouTubeReachReportParser.parse(csv, CtrScale.PERCENT).rows().getFirst().ctr()).isEqualByComparingTo("0.00045");
    }

    @Test
    void toleratesByteOrderMarkCarriageReturnsReorderedColumnsAndBadRows() {
        String csv = "﻿video_id,date,video_thumbnail_impressions,video_thumbnail_impressions_ctr,channel_id\r\n"
                + "vidA,2026-11-14,10,,UC1\r\n"
                + "vidB,not-a-date,10,1.0,UC1\r\n"
                + "short,row\r\n"
                + "\r\n";
        YouTubeReachReportParser.Result result = YouTubeReachReportParser.parse(csv, CtrScale.AUTO);

        assertThat(result.rows()).singleElement().satisfies(row -> {
            assertThat(row.videoId()).isEqualTo("vidA");
            assertThat(row.channelId()).isEqualTo("UC1");
            assertThat(row.ctr()).isNull();
        });
    }

    @Test
    void emptyFilesHaveNoRowsAndUnknownLayoutsAreRejected() {
        assertThat(YouTubeReachReportParser.parse("", CtrScale.AUTO).rows()).isEmpty();
        assertThat(YouTubeReachReportParser.parse(HEADER, CtrScale.AUTO).rows()).isEmpty();
        assertThatThrownBy(() -> YouTubeReachReportParser.parse("day,views\n20261114,3\n", CtrScale.AUTO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
