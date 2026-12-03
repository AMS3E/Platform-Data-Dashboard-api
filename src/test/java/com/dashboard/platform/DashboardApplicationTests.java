package com.dashboard.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.support.AbstractIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class DashboardApplicationTests extends AbstractIntegrationTest {

    @Test
    void contextLoadsAndLiquibaseSeedsRolesAndPermissions() {
        List<String> roles = jdbcTemplate.queryForList("SELECT code FROM roles ORDER BY code", String.class);
        assertThat(roles).containsExactly("ADMIN", "USER");

        List<String> userPermissions = jdbcTemplate.queryForList("""
                SELECT p.code FROM role_permissions rp
                JOIN roles r ON r.id = rp.role_id JOIN permissions p ON p.id = rp.permission_id
                WHERE r.code = 'USER' ORDER BY p.code
                """, String.class);
        assertThat(userPermissions)
                .containsExactly("analytics:read", "integration:manage", "sync:read", "sync:run");

        Integer adminPermissions = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE r.code = 'ADMIN'
                """, Integer.class);
        assertThat(adminPermissions).isEqualTo(7);
    }

    @Test
    void liquibaseCreatedIdentityAndAuditTablesWithConstraints() {
        List<String> tables = jdbcTemplate.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name IN
                  ('users','roles','permissions','role_permissions','user_roles','refresh_tokens','audit_logs')
                ORDER BY table_name
                """, String.class);
        assertThat(tables).hasSize(7);

        Integer emailUnique = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM pg_constraint WHERE conname = 'ux_users_email'
                """, Integer.class);
        assertThat(emailUnique).isEqualTo(1);
    }
}
