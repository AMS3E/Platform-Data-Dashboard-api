package com.dashboard.platform.oauth.repository;

import com.dashboard.platform.oauth.entity.OAuthState;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface OAuthStateRepository extends JpaRepository<OAuthState, String> {

    /**
     * Atomically marks a state as used. Returns 1 only for the first caller with an unexpired, unused state,
     * so a state can never be redeemed twice even under concurrent callbacks.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update OAuthState s set s.consumedAt = :now
            where s.stateHash = :hash and s.consumedAt is null and s.expiresAt > :now
            """)
    int consume(@Param("hash") String stateHash, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("delete from OAuthState s where s.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);
}
