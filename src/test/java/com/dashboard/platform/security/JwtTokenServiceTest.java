package com.dashboard.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.security.service.IssuedAccessToken;
import com.dashboard.platform.security.service.impl.JwtTokenServiceImpl;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtTokenServiceTest {

    private static final String SECRET = Base64.getEncoder().encodeToString("unit-test-jwt-signing-key-32byte".getBytes());
    private final SecurityConfig config = new SecurityConfig();
    private final AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "ana@example.com", "Ana",
            Set.of("USER"), Set.of("analytics:read", "integration:manage"));

    private JwtProperties properties(String secret, String audience) {
        return new JwtProperties(secret, "platform-dashboard", audience, Duration.ofMinutes(15), Duration.ofDays(7),
                Duration.ofSeconds(30), "pdd_refresh", true);
    }

    @Test
    void issuedTokenIsAcceptedAndCarriesRolesAndPermissions() {
        JwtProperties props = properties(SECRET, "platform-dashboard-api");
        SecretKey key = config.jwtSigningKey(props);
        IssuedAccessToken token = new JwtTokenServiceImpl(config.jwtEncoder(key), props, Clock.systemUTC())
                .issueAccessToken(user);

        Jwt jwt = config.jwtDecoder(key, props).decode(token.value());
        assertThat(jwt.getSubject()).isEqualTo(user.id().toString());
        assertThat(jwt.getClaimAsStringList("perms")).containsExactly("analytics:read", "integration:manage");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("USER");
        assertThat(jwt.getAudience()).containsExactly("platform-dashboard-api");
        assertThat(token.expiresAt()).isAfter(Instant.now().plus(Duration.ofMinutes(14)));
    }

    @Test
    void tokenWithWrongAudienceIsRejected() {
        JwtProperties issuing = properties(SECRET, "another-api");
        SecretKey key = config.jwtSigningKey(issuing);
        String token = new JwtTokenServiceImpl(config.jwtEncoder(key), issuing, Clock.systemUTC())
                .issueAccessToken(user).value();
        JwtDecoder decoder = config.jwtDecoder(key, properties(SECRET, "platform-dashboard-api"));
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        JwtProperties props = properties(SECRET, "platform-dashboard-api");
        String otherSecret = Base64.getEncoder().encodeToString("another-unit-test-key-of-32bytes".getBytes());
        JwtProperties otherProps = properties(otherSecret, "platform-dashboard-api");
        SecretKey otherKey = config.jwtSigningKey(otherProps);
        String forged = new JwtTokenServiceImpl(config.jwtEncoder(otherKey), otherProps, Clock.systemUTC())
                .issueAccessToken(user).value();
        JwtDecoder decoder = config.jwtDecoder(config.jwtSigningKey(props), props);
        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        JwtProperties props = properties(SECRET, "platform-dashboard-api");
        SecretKey key = config.jwtSigningKey(props);
        Clock past = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String token = new JwtTokenServiceImpl(config.jwtEncoder(key), props, past).issueAccessToken(user).value();
        assertThatThrownBy(() -> config.jwtDecoder(key, props).decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void missingOrShortSecretPreventsStartup() {
        assertThatThrownBy(() -> config.jwtSigningKey(properties("", "a"))).isInstanceOf(IllegalStateException.class);
        String shortKey = Base64.getEncoder().encodeToString("too-short".getBytes());
        assertThatThrownBy(() -> config.jwtSigningKey(properties(shortKey, "a"))).isInstanceOf(IllegalStateException.class);
    }
}
