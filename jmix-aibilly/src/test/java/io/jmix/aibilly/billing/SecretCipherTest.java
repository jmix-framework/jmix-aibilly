package io.jmix.aibilly.billing;

import io.jmix.aibilly.service.gateway.SecretCipher;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Upstream secrets at rest: AES-GCM round trip with a random IV, unreadable with another key,
 * refused without a key.
 */
class SecretCipherTest {

    @Test
    void roundTripsWithAFreshIvEachTime() {
        SecretCipher cipher = new SecretCipher("deployment-key");

        String first = cipher.encrypt("sk-external-123");
        String second = cipher.encrypt("sk-external-123");

        assertThat(first).startsWith("v1:").doesNotContain("sk-external").isNotEqualTo(second);
        assertThat(cipher.decrypt(first)).isEqualTo("sk-external-123");
        assertThat(cipher.decrypt(second)).isEqualTo("sk-external-123");
    }

    @Test
    void anotherKeyCannotDecrypt() {
        String stored = new SecretCipher("key-a").encrypt("secret");

        assertThatThrownBy(() -> new SecretCipher("key-b").decrypt(stored)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutAKeyNothingIsStored() {
        SecretCipher cipher = new SecretCipher((String) null);

        assertThat(cipher.configured()).isFalse();
        assertThatThrownBy(() -> cipher.encrypt("secret")).isInstanceOf(IllegalStateException.class);
    }
}
