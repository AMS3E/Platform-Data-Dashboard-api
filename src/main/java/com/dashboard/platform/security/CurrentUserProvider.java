package com.dashboard.platform.security;

import com.dashboard.platform.common.exception.UnauthorizedException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** Reads the current {@link AuthenticatedUser} from the security context (JWT claims). */
@Component
public class CurrentUserProvider {

    public Optional<AuthenticatedUser> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken token) {
            return Optional.of(fromJwt(token.getToken()));
        }
        return Optional.empty();
    }

    public AuthenticatedUser require() {
        return current().orElseThrow(() -> new UnauthorizedException("unauthorized", "Authentication is required."));
    }

    public UUID requireUserId() {
        return require().id();
    }

    static AuthenticatedUser fromJwt(Jwt jwt) {
        return new AuthenticatedUser(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString(JwtClaimNames.EMAIL),
                jwt.getClaimAsString(JwtClaimNames.NAME),
                toSet(jwt.getClaim(JwtClaimNames.ROLES)),
                toSet(jwt.getClaim(JwtClaimNames.PERMISSIONS)));
    }

    private static Set<String> toSet(Object claim) {
        if (claim instanceof Collection<?> values) {
            return values.stream().map(String::valueOf).collect(Collectors.toUnmodifiableSet());
        }
        return Set.copyOf(List.of());
    }
}
