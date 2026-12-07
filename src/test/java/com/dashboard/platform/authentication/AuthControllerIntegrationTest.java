package com.dashboard.platform.authentication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockCookie;
import org.springframework.test.web.servlet.MvcResult;

class AuthControllerIntegrationTest extends AbstractIntegrationTest {

    @Test
    void registerCreatesUserWithUserRoleAndNeverReturnsPasswordHash() throws Exception {
        String email = uniqueEmail();
        MvcResult result = register(email, PASSWORD);
        String body = result.getResponse().getContentAsString();

        assertThat(body).doesNotContain("password").doesNotContain("{bcrypt}");
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"displayName\":\"Again\",\"password\":\"%s\"}".formatted(email, PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("email-already-registered"));

        String storedHash = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = ?",
                String.class, email);
        assertThat(storedHash).startsWith("{bcrypt}").doesNotContain(PASSWORD);
    }

    @Test
    void registerValidatesInputAsProblemDetails() throws Exception {
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"displayName\":\"\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", "application/problem+json"))
                .andExpect(jsonPath("$.code").value("validation-failed"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("email")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("password")))
                .andExpect(jsonPath("$.requestId", notNullValue()));
    }

    @Test
    void registerRejectsCommonPasswordsAndPasswordsContainingTheEmail() throws Exception {
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"displayName\":\"A\",\"password\":\"password1234\"}".formatted(uniqueEmail())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("password"));

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"jane.doe@example.com\",\"displayName\":\"Jane\",\"password\":\"x-jane.doe-x-9876\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    @Test
    void loginReturnsAccessTokenAndSecureHttpOnlyStrictRefreshCookie() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email.toUpperCase(), PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken", notNullValue()))
                .andExpect(jsonPath("$.user.roles", containsInAnyOrder("USER")))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();

        MockCookie cookie = (MockCookie) result.getResponse().getCookie(REFRESH_COOKIE);
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo("/api/auth");
        assertThat(cookie.getMaxAge()).isPositive();
    }

    @Test
    void loginWithoutRememberMeSetsABrowserSessionCookieThatRotationKeeps() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\",\"rememberMe\":false}".formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = result.getResponse().getCookie(REFRESH_COOKIE);
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(result.getResponse().getHeader("Set-Cookie")).doesNotContain("Max-Age").doesNotContain("Expires");

        MvcResult rotated = mockMvc.perform(post("/api/auth/refresh").cookie(cookie).header("X-Requested-With", "pdd"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(rotated.getResponse().getCookie(REFRESH_COOKIE).getValue()).isNotEqualTo(cookie.getValue());
        assertThat(rotated.getResponse().getHeader("Set-Cookie")).doesNotContain("Max-Age");

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\",\"rememberMe\":true}".formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=")));
    }

    @Test
    void loginWithWrongPasswordOrUnknownEmailReturnsGenericError() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD);

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"wrong-password-123\"}".formatted(email)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid-credentials"));
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"whatever-123456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid-credentials"));
    }

    @Test
    void accountIsLockedAfterFiveFailedAttempts() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD);
        String wrong = "{\"email\":\"%s\",\"password\":\"wrong-password-123\"}".formatted(email);
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(wrong))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(wrong))
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("account-locked"))
                .andExpect(header().exists("Retry-After"));
        // Even the correct password is refused while locked.
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)))
                .andExpect(status().isLocked());

        Integer auditEntries = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'ACCOUNT_LOCKED'", Integer.class);
        assertThat(auditEntries).isEqualTo(1);
    }

    @Test
    void meRequiresAValidBearerToken() throws Exception {
        Session session = registerAndLogin();
        mockMvc.perform(get("/api/auth/me").header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(session.email()))
                .andExpect(jsonPath("$.permissions", hasItem("integration:manage")));

        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthorized"));
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid-token"));
    }

    @Test
    void refreshRotatesTokenAndReuseOutsideGraceRevokesTheFamily() throws Exception {
        Session session = registerAndLogin();
        Cookie original = session.refreshCookie();

        MvcResult rotated = mockMvc.perform(post("/api/auth/refresh").cookie(original)
                        .header("X-Requested-With", "pdd"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken", notNullValue()))
                .andReturn();
        Cookie next = rotated.getResponse().getCookie(REFRESH_COOKIE);
        assertThat(next).isNotNull();
        assertThat(next.getValue()).isNotEqualTo(original.getValue());

        // Simulate reuse after the grace period by back-dating the rotation.
        jdbcTemplate.update("UPDATE refresh_tokens SET revoked_at = now() - interval '1 hour' WHERE revoked_reason = 'ROTATED'");
        mockMvc.perform(post("/api/auth/refresh").cookie(original).header("X-Requested-With", "pdd"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid-refresh-token"));

        // The whole family is revoked, including the token issued by the rotation.
        mockMvc.perform(post("/api/auth/refresh").cookie(next).header("X-Requested-With", "pdd"))
                .andExpect(status().isUnauthorized());
        Integer reuseAudits = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'REFRESH_TOKEN_REUSE_DETECTED'", Integer.class);
        assertThat(reuseAudits).isEqualTo(1);
    }

    @Test
    void concurrentRefreshWithinGracePeriodIssuesSiblingToken() throws Exception {
        Session session = registerAndLogin();
        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie()).header("X-Requested-With", "pdd"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie()).header("X-Requested-With", "pdd"))
                .andExpect(status().isOk());
    }

    @Test
    void refreshAndLogoutRequireTheCsrfHeaderAndAllowedOrigin() throws Exception {
        Session session = registerAndLogin();
        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("csrf-check-failed"));
        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie())
                        .header("X-Requested-With", "pdd").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie())
                        .header("X-Requested-With", "pdd").header("Origin", "http://localhost:3000"))
                .andExpect(status().isOk());
    }

    @Test
    void logoutRevokesTheSessionAndClearsTheCookie() throws Exception {
        Session session = registerAndLogin();
        MvcResult result = mockMvc.perform(post("/api/auth/logout").cookie(session.refreshCookie())
                        .header("X-Requested-With", "pdd"))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(result.getResponse().getCookie(REFRESH_COOKIE).getMaxAge()).isZero();

        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie()).header("X-Requested-With", "pdd"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void changePasswordRevokesOtherSessionsButKeepsTheCurrentOne() throws Exception {
        Session first = registerAndLogin();
        Session second = login(first.email(), PASSWORD);

        mockMvc.perform(post("/api/auth/change-password").header("Authorization", first.bearer())
                        .cookie(first.refreshCookie()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"%s\",\"newPassword\":\"Another-Strong-Pass-42\"}".formatted(PASSWORD)))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/auth/refresh").cookie(second.refreshCookie()).header("X-Requested-With", "pdd"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh").cookie(first.refreshCookie()).header("X-Requested-With", "pdd"))
                .andExpect(status().isOk());
        login(first.email(), "Another-Strong-Pass-42");
    }

    @Test
    void changePasswordRejectsWrongCurrentPassword() throws Exception {
        Session session = registerAndLogin();
        mockMvc.perform(post("/api/auth/change-password").header("Authorization", session.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"not-my-password-1\",\"newPassword\":\"Another-Strong-Pass-42\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("currentPassword"));
    }
}
