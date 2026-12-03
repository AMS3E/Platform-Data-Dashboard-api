package com.dashboard.platform.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.common.util.Hashing;
import com.dashboard.platform.common.util.SecureTokens;
import com.dashboard.platform.common.util.UuidV7;
import com.dashboard.platform.common.validation.StrongPasswordValidator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CommonUtilitiesTest {

    @Test
    void uuidV7HasVersionAndVariantBitsAndIsTimeOrdered() throws InterruptedException {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(UuidV7.generate());
            Thread.sleep(2);
        }
        ids.forEach(id -> {
            assertThat(id.version()).isEqualTo(7);
            assertThat(id.variant()).isEqualTo(2);
        });
        assertThat(ids).isSortedAccordingTo(UUID::compareTo);
    }

    @Test
    void secureTokensAreUrlSafeAndUnique() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String token = SecureTokens.randomUrlSafe(32);
            assertThat(token).matches("[A-Za-z0-9_-]{43}");
            tokens.add(token);
        }
        assertThat(tokens).hasSize(100);
    }

    @Test
    void sha256HexAndConstantTimeEquals() {
        String hash = Hashing.sha256Hex("abc");
        assertThat(hash).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(Hashing.constantTimeEquals(hash, Hashing.sha256Hex("abc"))).isTrue();
        assertThat(Hashing.constantTimeEquals(hash, Hashing.sha256Hex("abd"))).isFalse();
        assertThat(Hashing.constantTimeEquals(null, hash)).isFalse();
    }

    @Test
    void strongPasswordValidatorRejectsCommonAndLowVarietyPasswords() {
        StrongPasswordValidator validator = new StrongPasswordValidator();
        assertThat(validator.isValid("Correct-Horse-Battery-9", null)).isTrue();
        assertThat(validator.isValid("PASSWORD1234", null)).isFalse();
        assertThat(validator.isValid("aaaaaaaaaaaaaab", null)).isFalse();
        assertThat(validator.isValid(null, null)).isTrue();
    }
}
