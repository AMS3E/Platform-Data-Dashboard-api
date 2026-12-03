package com.dashboard.platform.oauth.service.impl;

import com.dashboard.platform.config.CredentialProperties;
import com.dashboard.platform.oauth.service.CredentialEncryptionService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * AES-256-GCM with a versioned key ring. Layout: {@code [key version: 1 byte][IV: 12 bytes][ciphertext + tag]}.
 * Keys come from CREDENTIAL_KEYS; the application refuses to start without a valid active key.
 */
@Service
public class CredentialEncryptionServiceImpl implements CredentialEncryptionService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final Map<Integer, SecretKey> keys;
    private final int activeVersion;
    private final SecureRandom random = new SecureRandom();

    public CredentialEncryptionServiceImpl(CredentialProperties properties) {
        this.keys = parseKeys(properties.keys());
        this.activeVersion = properties.activeKeyVersion() > 0 ? properties.activeKeyVersion() : 1;
        if (!keys.containsKey(activeVersion)) {
            throw new IllegalStateException("CREDENTIAL_ACTIVE_KEY refers to key version " + activeVersion
                    + ", which is not present in CREDENTIAL_KEYS.");
        }
    }

    @Override
    public byte[] encrypt(String plaintext, String associatedData) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeVersion), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(1 + IV_LENGTH + encrypted.length)
                    .put((byte) activeVersion).put(iv).put(encrypted).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Credential encryption failed.", e);
        }
    }

    @Override
    public String decrypt(byte[] ciphertext, String associatedData) {
        if (ciphertext == null || ciphertext.length < 1 + IV_LENGTH + 16) {
            throw new IllegalStateException("Stored credential is malformed.");
        }
        int version = Byte.toUnsignedInt(ciphertext[0]);
        SecretKey key = keys.get(version);
        if (key == null) {
            throw new IllegalStateException("Stored credential uses unknown key version " + version + ".");
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, ciphertext, 1, IV_LENGTH));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(ciphertext, 1 + IV_LENGTH, ciphertext.length - 1 - IV_LENGTH);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Stored credential cannot be decrypted.", e);
        }
    }

    @Override
    public int activeKeyVersion() {
        return activeVersion;
    }

    private static Map<Integer, SecretKey> parseKeys(String spec) {
        if (spec == null || spec.isBlank()) {
            throw new IllegalStateException("CREDENTIAL_KEYS is not set. Provide \"1:<base64 32-byte key>\".");
        }
        Map<Integer, SecretKey> result = new HashMap<>();
        for (String entry : spec.split(",")) {
            String[] parts = entry.trim().split(":", 2);
            if (parts.length != 2) {
                throw new IllegalStateException("CREDENTIAL_KEYS entries must look like \"<version>:<base64 key>\".");
            }
            int version = Integer.parseInt(parts[0].trim());
            if (version < 1 || version > 255) {
                throw new IllegalStateException("Credential key versions must be between 1 and 255.");
            }
            byte[] key = Base64.getDecoder().decode(parts[1].trim());
            if (key.length != 32) {
                throw new IllegalStateException("Credential key version " + version + " must decode to 32 bytes.");
            }
            result.put(version, new SecretKeySpec(key, "AES"));
        }
        return Map.copyOf(result);
    }
}
