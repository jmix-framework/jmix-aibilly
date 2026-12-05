package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.AibillyProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts upstream provider secrets at rest: AES-256-GCM with a random 96-bit IV per value,
 * stored as {@code v1:<base64(iv | ciphertext+tag)>}. The key is SHA-256 of the deployment's
 * {@code jmix.aibilly.secret-key}; without one, secrets cannot
 * be stored. Decrypted values are used only to authenticate upstream calls and never returned to
 * the UI.
 */
@Component("aibilly_SecretCipher")
public class SecretCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final @Nullable SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public SecretCipher(AibillyProperties properties) {
        this(properties.getSecretKey());
    }

    /**
     * @param secretKey the key material, or blank for none
     */
    public SecretCipher(@Nullable String secretKey) {
        this.key = StringUtils.hasText(secretKey) ? new SecretKeySpec(sha256(secretKey), "AES") : null;
    }

    /**
     * @return whether a key is configured
     */
    public boolean configured() {
        return key != null;
    }

    /**
     * @param plain the secret
     * @return the stored form
     * @throws IllegalStateException without a configured key
     */
    public String encrypt(String plain) {
        SecretKeySpec k = requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot encrypt the secret", e);
        }
    }

    /**
     * @param stored the stored form
     * @return the secret
     * @throws IllegalStateException without a key, or when the value was encrypted with another key
     */
    public String decrypt(String stored) {
        SecretKeySpec k = requireKey();
        if (!stored.startsWith(PREFIX)) {
            throw new IllegalStateException("Unknown secret format");
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot decrypt the secret (wrong jmix.aibilly.secret-key?)", e);
        }
    }

    private SecretKeySpec requireKey() {
        if (key == null) {
            throw new IllegalStateException("No secret key configured (jmix.aibilly.secret-key)");
        }
        return key;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
