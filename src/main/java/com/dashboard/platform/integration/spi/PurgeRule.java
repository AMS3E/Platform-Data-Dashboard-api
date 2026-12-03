package com.dashboard.platform.integration.spi;

/** What happens to stored data when a connection is disconnected or revoked. */
public enum PurgeRule {
    /** Keep historical metrics; only credentials are deleted. */
    KEEP,
    /** Delete data obtained with the owner's authorization (YouTube Developer Policies III.D.2.3). */
    DELETE_AUTHORIZED_DATA
}
