package com.dashboard.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Key ring for encrypting platform credentials at rest.
 *
 * @param keys             {@code "1:<base64 32 bytes>,2:<base64 32 bytes>"} (from CREDENTIAL_KEYS / secret manager)
 * @param activeKeyVersion version used for new encryptions; older versions remain readable for rotation
 */
@ConfigurationProperties(prefix = "pdd.credentials")
public record CredentialProperties(String keys, int activeKeyVersion) {

    @Override
    public String toString() {
        return "CredentialProperties[keys=***, activeKeyVersion=" + activeKeyVersion + "]";
    }
}
