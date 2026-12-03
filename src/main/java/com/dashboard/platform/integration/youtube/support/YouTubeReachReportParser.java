package com.dashboard.platform.integration.youtube.support;

import com.dashboard.platform.integration.youtube.config.YouTubeProperties.CtrScale;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses YouTube Reporting API {@code channel_reach_basic_a1} files: CSV with the columns {@code date}
 * (YYYYMMDD), {@code channel_id}, {@code video_id}, {@code video_thumbnail_impressions} and
 * {@code video_thumbnail_impressions_ctr}, one row per video and day. Click-through rates are returned as
 * fractions (0.05 = 5%), whatever scale the file uses.
 */
public final class YouTubeReachReportParser {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** One video's values for one day; {@code ctr} is a fraction, or null when the file has no rate. */
    public record Row(LocalDate date, String channelId, String videoId, BigDecimal impressions, BigDecimal ctr) {
    }

    /** @param percentScale whether the file's rates were percentages (and were divided by 100) */
    public record Result(List<Row> rows, boolean percentScale) {
    }

    private YouTubeReachReportParser() {
    }

    public static Result parse(String csv, CtrScale scale) {
        if (csv == null || csv.isBlank()) {
            return new Result(List.of(), false);
        }
        String[] lines = csv.strip().split("\\r?\\n");
        String[] header = lines[0].replace("﻿", "").split(",", -1);
        int date = index(header, "date");
        int channel = index(header, "channel_id");
        int video = index(header, "video_id");
        int impressions = index(header, "video_thumbnail_impressions");
        int ctr = index(header, "video_thumbnail_impressions_ctr");
        if (date < 0 || video < 0 || impressions < 0) {
            throw new IllegalArgumentException("Unexpected reach report columns: " + lines[0]);
        }
        List<String[]> cells = new ArrayList<>();
        boolean anyAboveOne = false;
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            String[] values = lines[i].split(",", -1);
            if (values.length < header.length) {
                continue;
            }
            cells.add(values);
            BigDecimal rate = ctr < 0 ? null : decimal(values[ctr]);
            if (rate != null && rate.compareTo(BigDecimal.ONE) > 0) {
                anyAboveOne = true;
            }
        }
        // Google documents the rate as a percentage without saying how it is written. A fraction can never exceed
        // 1, so a file with any rate above 1 uses percentages.
        boolean percent = switch (scale) {
            case PERCENT -> true;
            case RATIO -> false;
            case AUTO -> anyAboveOne;
        };
        List<Row> rows = new ArrayList<>(cells.size());
        for (String[] values : cells) {
            LocalDate day = day(values[date]);
            BigDecimal count = decimal(values[impressions]);
            if (day == null || count == null || values[video].isBlank()) {
                continue;
            }
            BigDecimal rate = ctr < 0 ? null : decimal(values[ctr]);
            if (rate != null && percent) {
                rate = rate.divide(HUNDRED, MathContext.DECIMAL64);
            }
            rows.add(new Row(day, channel < 0 ? null : values[channel].trim(), values[video].trim(), count, rate));
        }
        return new Result(rows, percent);
    }

    private static int index(String[] header, String name) {
        for (int i = 0; i < header.length; i++) {
            if (name.equals(header[i].trim().toLowerCase(Locale.ROOT))) {
                return i;
            }
        }
        return -1;
    }

    private static LocalDate day(String value) {
        String v = value.trim();
        try {
            return v.length() == 8 ? LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE) : LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static BigDecimal decimal(String value) {
        String v = value.trim();
        if (v.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
