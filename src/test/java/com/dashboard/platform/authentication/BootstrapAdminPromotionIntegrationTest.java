package com.dashboard.platform.authentication;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.authentication.support.BootstrapAdminInitializer;
import com.dashboard.platform.support.AbstractIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * BOOTSTRAP_ADMIN_EMAIL promotes an existing user only while no active administrator exists (installations
 * where the owner registered before configuring an administrator). No password is needed or changed.
 */
@TestPropertySource(properties = "pdd.auth.bootstrap-admin.email=Owner@Example.com")
class BootstrapAdminPromotionIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    BootstrapAdminInitializer initializer;

    List<String> rolesOf(String email) {
        return jdbcTemplate.queryForList("""
                SELECT r.code FROM users u JOIN user_roles ur ON ur.user_id = u.id JOIN roles r ON r.id = ur.role_id
                WHERE u.email = ? ORDER BY r.code""", String.class, email);
    }

    @Test
    void promotesTheConfiguredUserWhenNoAdministratorExists() throws Exception {
        register("owner@example.com", PASSWORD);
        String hashBefore = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class,
                "owner@example.com");

        initializer.run(null);

        assertThat(rolesOf("owner@example.com")).containsExactly("ADMIN", "USER");
        assertThat(jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class,
                "owner@example.com")).isEqualTo(hashBefore);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'USER_ROLES_CHANGED' AND details LIKE '%bootstrap-admin-promotion%'",
                Integer.class)).isEqualTo(1);
        // The promoted user signs in with the administrator permissions.
        Session session = login("owner@example.com", PASSWORD);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/users")
                        .header("Authorization", session.bearer()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    @Test
    void doesNothingOnceAnAdministratorExists() throws Exception {
        registerAndLoginAdmin();
        register("owner@example.com", PASSWORD);

        initializer.run(null);

        assertThat(rolesOf("owner@example.com")).containsExactly("USER");
    }
}
