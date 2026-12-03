package com.dashboard.platform.security.service.impl;

import com.dashboard.platform.common.util.UuidV7;
import com.dashboard.platform.security.AuthenticatedUser;
import com.dashboard.platform.security.JwtClaimNames;
import com.dashboard.platform.security.JwtProperties;
import com.dashboard.platform.security.service.IssuedAccessToken;
import com.dashboard.platform.security.service.JwtTokenService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class JwtTokenServiceImpl implements JwtTokenService {

    private final JwtEncoder jwtEncoder;
    private final JwtProperties properties;
    private final Clock clock;

    @Override
    public IssuedAccessToken issueAccessToken(AuthenticatedUser user) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject(user.id().toString())
                .issuedAt(now)
                .notBefore(now)
                .expiresAt(expiresAt)
                .id(UuidV7.generate().toString())
                .claim(JwtClaimNames.EMAIL, user.email())
                .claim(JwtClaimNames.NAME, user.displayName())
                .claim(JwtClaimNames.ROLES, List.copyOf(new TreeSet<>(user.roles())))
                .claim(JwtClaimNames.PERMISSIONS, List.copyOf(new TreeSet<>(user.permissions())))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedAccessToken(token, expiresAt);
    }
}
