package com.dashboard.platform.authentication.repository;

import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.entity.UserStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    @EntityGraph(attributePaths = "roles")
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    @EntityGraph(attributePaths = "roles")
    Optional<User> findWithRolesById(UUID id);

    long countByRoles_CodeAndStatus(String roleCode, UserStatus status);

    /**
     * @param pattern lower-case LIKE pattern such as {@code %smith%}, or {@code null} for no text filter
     */
    @EntityGraph(attributePaths = "roles")
    @Query(value = """
            select u from User u
            where (:pattern is null or lower(u.email) like :pattern or lower(u.displayName) like :pattern)
              and (:status is null or u.status = :status)
            """,
            countQuery = """
            select count(u) from User u
            where (:pattern is null or lower(u.email) like :pattern or lower(u.displayName) like :pattern)
              and (:status is null or u.status = :status)
            """)
    Page<User> search(@Param("pattern") String pattern, @Param("status") UserStatus status, Pageable pageable);
}
