package com.dashboard.platform.authentication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.entity.UserStatus;
import com.dashboard.platform.authentication.repository.UserRepository;
import com.dashboard.platform.authorization.repository.RoleRepository;
import com.dashboard.platform.support.TestcontainersConfiguration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class UserRepositoryTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /** Runs inside the test transaction, so it is rolled back together with the test data. */
    @org.junit.jupiter.api.BeforeEach
    void isolateFromOtherTestClasses() {
        jdbcTemplate.execute("TRUNCATE TABLE users CASCADE");
    }

    private User newUser(String email, String name) {
        return User.builder().email(email).displayName(name).passwordHash("{bcrypt}x")
                .roles(new HashSet<>(Set.of(roleRepository.findByCode("USER").orElseThrow()))).build();
    }

    @Test
    void findsByEmailWithRolesAndSearchesByNameOrEmail() {
        userRepository.saveAndFlush(newUser("ana@example.com", "Ana Smith"));
        userRepository.saveAndFlush(newUser("bob@example.com", "Bob Jones"));

        assertThat(userRepository.findByEmail("ana@example.com")).get()
                .satisfies(u -> assertThat(u.getRoles()).extracting("code").containsExactly("USER"));
        assertThat(userRepository.search("%smith%", null, PageRequest.of(0, 10)).getContent())
                .extracting(User::getEmail).containsExactly("ana@example.com");
        assertThat(userRepository.search(null, UserStatus.ACTIVE, PageRequest.of(0, 10)).getTotalElements())
                .isEqualTo(2);
        assertThat(userRepository.countByRoles_CodeAndStatus("USER", UserStatus.ACTIVE)).isEqualTo(2);
    }

    @Test
    void emailMustBeUnique() {
        userRepository.saveAndFlush(newUser("dup@example.com", "One"));
        assertThatThrownBy(() -> userRepository.saveAndFlush(newUser("dup@example.com", "Two")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsNonLowercaseEmails() {
        assertThatThrownBy(() -> userRepository.saveAndFlush(newUser("Upper@Example.com", "Upper")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
