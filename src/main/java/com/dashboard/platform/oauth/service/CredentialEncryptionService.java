package com.dashboard.platform.oauth.service;

/**
 * Authenticated encryption for platform credentials at rest (AES-256-GCM). The associated data binds a ciphertext
 * to its row and column; decrypting with different associated data fails.
 */
public interface CredentialEncryptionService {

    byte[] encrypt(String plaintext, String associatedData);

    String decrypt(byte[] ciphertext, String associatedData);

    int activeKeyVersion();
}
