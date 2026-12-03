package com.dashboard.platform.authentication;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class UserAdminControllerIntegrationTest extends AbstractIntegrationTest {

    @Test
    void regularUsersCannotReachAdministrationEndpoints() throws Exception {
        Session user = registerAndLogin();
        mockMvc.perform(get("/api/users").header("Authorization", user.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("forbidden"));
        mockMvc.perform(get("/api/roles").header("Authorization", user.bearer()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/audit-logs").header("Authorization", user.bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanListUsersRolesAndAuditLog() throws Exception {
        Session admin = registerAndLoginAdmin();
        registerAndLogin();

        mockMvc.perform(get("/api/users").header("Authorization", admin.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].email").exists())
                .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());
        mockMvc.perform(get("/api/roles").header("Authorization", admin.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].code", containsInAnyOrder("USER", "ADMIN")));
        mockMvc.perform(get("/api/audit-logs").header("Authorization", admin.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements", greaterThanOrEqualTo(2)));
        mockMvc.perform(get("/api/audit-logs").param("action", "LOGIN_SUCCEEDED").header("Authorization", admin.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("LOGIN_SUCCEEDED"));
    }

    @Test
    void disablingAUserRevokesSessionsAndBlocksLogin() throws Exception {
        Session admin = registerAndLoginAdmin();
        Session user = registerAndLogin();

        mockMvc.perform(patch("/api/users/{id}/status", user.userId()).header("Authorization", admin.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISABLED"));

        mockMvc.perform(post("/api/auth/refresh").cookie(user.refreshCookie()).header("X-Requested-With", "pdd"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(user.email(), PASSWORD)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void lastAdministratorIsProtected() throws Exception {
        Session admin = registerAndLoginAdmin();
        mockMvc.perform(put("/api/users/{id}/roles", admin.userId()).header("Authorization", admin.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"USER\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("last-admin"));
        mockMvc.perform(patch("/api/users/{id}/status", admin.userId()).header("Authorization", admin.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("cannot-disable-self"));
    }

    @Test
    void adminCanPromoteAUserAndUnknownRolesAreRejected() throws Exception {
        Session admin = registerAndLoginAdmin();
        Session user = registerAndLogin();
        mockMvc.perform(put("/api/users/{id}/roles", user.userId()).header("Authorization", admin.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"USER\",\"ADMIN\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", containsInAnyOrder("USER", "ADMIN")));
        mockMvc.perform(put("/api/users/{id}/roles", user.userId()).header("Authorization", admin.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"SUPERUSER\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("unknown-role"));
    }
}
