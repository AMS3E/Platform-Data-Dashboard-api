package com.dashboard.platform.synchronization.repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC implementation of {@link AccountSyncStateRepository} (PostgreSQL upserts). */
@Repository
@RequiredArgsConstructor
public class AccountSyncStateRepositoryImpl implements AccountSyncStateRepository {

    private static final int MAX_VALUE_LENGTH = 1000;
    private static final String UPSERT = """
            INSERT INTO platform_account_sync_state (platform_account_id, state_key, state_value, updated_at)
            VALUES (?, ?, ?, now())
            ON CONFLICT (platform_account_id, state_key)
            DO UPDATE SET state_value = EXCLUDED.state_value, updated_at = now()
            """;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public Map<String, String> findAll(UUID accountId) {
        Map<String, String> state = new LinkedHashMap<>();
        jdbcTemplate.query("SELECT state_key, state_value FROM platform_account_sync_state WHERE platform_account_id = ?",
                rs -> {
                    state.put(rs.getString(1), rs.getString(2));
                }, accountId);
        return state;
    }

    @Override
    public void putAll(UUID accountId, Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        List<Object[]> rows = new ArrayList<>();
        values.forEach((key, value) -> {
            if (key != null && value != null) {
                rows.add(new Object[] {accountId, key,
                        value.length() > MAX_VALUE_LENGTH ? value.substring(0, MAX_VALUE_LENGTH) : value});
            }
        });
        jdbcTemplate.batchUpdate(UPSERT, rows);
    }
}
