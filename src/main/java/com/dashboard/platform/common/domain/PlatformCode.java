package com.dashboard.platform.common.domain;

import java.util.Arrays;

/** Supported platforms. JSON uses the enum name; URLs use the lowercase slug; the database uses {@link #id()}. */
public enum PlatformCode {
    FACEBOOK("facebook", (short) 1, "Facebook"),
    YOUTUBE("youtube", (short) 2, "YouTube"),
    TIKTOK("tiktok", (short) 3, "TikTok"),
    GOOGLE_ANALYTICS("google-analytics", (short) 4, "Google Analytics 4");

    private final String slug;
    private final short id;
    private final String displayName;

    PlatformCode(String slug, short id, String displayName) {
        this.slug = slug;
        this.id = id;
        this.displayName = displayName;
    }

    public String slug() {
        return slug;
    }

    public short id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public static PlatformCode fromSlug(String value) {
        return Arrays.stream(values())
                .filter(p -> p.slug.equalsIgnoreCase(value) || p.name().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown platform: " + value));
    }

    public static PlatformCode fromId(short id) {
        return Arrays.stream(values()).filter(p -> p.id == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown platform id: " + id));
    }
}
