package com.dashboard.platform.integration.spi;

import java.time.LocalDate;

/**
 * How the platform currently names and shows an account; null fields are left unchanged.
 *
 * @param description the account's description as the platform returns it (may be empty)
 * @param countryCode ISO 3166-1 alpha-2 country the owner set, when the platform reports one
 * @param createdOn   the day the account was created on the platform
 */
public record AccountProfile(String displayName, String handle, String avatarUrl, String description,
        String countryCode, LocalDate createdOn) {

    public AccountProfile(String displayName, String handle, String avatarUrl) {
        this(displayName, handle, avatarUrl, null, null, null);
    }
}
