package com.dashboard.platform.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.config.CredentialProperties;
import com.dashboard.platform.oauth.service.impl.CredentialEncryptionServiceImpl;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class CredentialEncryptionServiceTest {

    private static final String KEY1 = Base64.getEncoder().encodeToString("unit-test-credential-key-one-32b".getBytes());
    private static final String KEY2 = Base64.getEncoder().encodeToString("unit-test-credential-key-two-32b".getBytes());

    @Test
    void roundTripWithAssociatedData() {
        CredentialEncryptionServiceImpl service = new CredentialEncryptionServiceImpl(new CredentialProperties("1:" + KEY1, 1));
        byte[] encrypted = service.encrypt("ya29.secret-token", "row-1:access");
        assertThat(new String(encrypted, StandardCharsets.ISO_8859_1)).doesNotContain("ya29.secret-token");
        assertThat(encrypted[0]).isEqualTo((byte) 1);
        assertThat(service.decrypt(encrypted, "row-1:access")).isEqualTo("ya29.secret-token");
        assertThat(service.encrypt("same", "a")).isNotEqualTo(service.encrypt("same", "a"));
    }

    @Test
    void ciphertextIsBoundToItsRowAndColumn() {
        CredentialEncryptionServiceImpl service = new CredentialEncryptionServiceImpl(new CredentialProperties("1:" + KEY1, 1));
        byte[] encrypted = service.encrypt("token", "row-1:access");
        assertThatThrownBy(() -> service.decrypt(encrypted, "row-2:access")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.decrypt(encrypted, "row-1:refresh")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void tamperedCiphertextIsRejected() {
        CredentialEncryptionServiceImpl service = new CredentialEncryptionServiceImpl(new CredentialProperties("1:" + KEY1, 1));
        byte[] encrypted = service.encrypt("token", "aad");
        encrypted[encrypted.length - 1] ^= 0x01;
        assertThatThrownBy(() -> service.decrypt(encrypted, "aad")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keyRotationKeepsOldCiphertextsReadable() {
        CredentialEncryptionServiceImpl v1 = new CredentialEncryptionServiceImpl(new CredentialProperties("1:" + KEY1, 1));
        byte[] old = v1.encrypt("token", "aad");
        CredentialEncryptionServiceImpl rotated = new CredentialEncryptionServiceImpl(
                new CredentialProperties("1:" + KEY1 + ",2:" + KEY2, 2));
        assertThat(rotated.decrypt(old, "aad")).isEqualTo("token");
        assertThat(rotated.encrypt("token", "aad")[0]).isEqualTo((byte) 2);
        assertThat(rotated.activeKeyVersion()).isEqualTo(2);
    }

    @Test
    void missingOrInvalidKeysPreventStartup() {
        assertThatThrownBy(() -> new CredentialEncryptionServiceImpl(new CredentialProperties("", 1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CredentialEncryptionServiceImpl(new CredentialProperties("1:c2hvcnQ=", 1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CredentialEncryptionServiceImpl(new CredentialProperties("1:" + KEY1, 2)))
                .isInstanceOf(IllegalStateException.class);
    }
}
