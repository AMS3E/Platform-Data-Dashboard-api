package com.dashboard.platform.integration.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** PKCE challenges for the RFC 7636 Appendix B verifier: standard base64url and TikTok's hex encoding. */
class PkceTest {

    static final String RFC_VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";

    @Test
    void standardChallengeIsBase64UrlOfTheSha256() {
        assertThat(Pkce.s256Challenge(RFC_VERIFIER)).isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
    }

    @Test
    void tikTokChallengeIsLowercaseHexOfTheSameSha256() {
        assertThat(Pkce.hexS256Challenge(RFC_VERIFIER))
                .isEqualTo("13d31e961a1ad8ec2f16b10c4c982e0876a878ad6df144566ee1894acb70f9c3");
    }

    @Test
    void verifiersUseOnlyUnreservedCharactersWithinTheAllowedLength() {
        assertThat(Pkce.newVerifier()).matches("[A-Za-z0-9._~-]{43,128}");
    }
}
