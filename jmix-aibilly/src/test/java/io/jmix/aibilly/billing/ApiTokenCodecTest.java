package io.jmix.aibilly.billing;

import io.jmix.aibilly.service.ApiTokenCodec;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The token format and its storage hash: {@code jai_} + 43 base64url characters, a stable
 * lower-case SHA-256, a display prefix that reveals only the first 8 random characters.
 */
class ApiTokenCodecTest {

    private final SecureRandom random = new SecureRandom();

    @Test
    void generatesSchemePrefixedUrlSafeTokens() {
        String token = ApiTokenCodec.generate(random);

        assertThat(token).startsWith("jai_").hasSize(4 + 43);
        assertThat(token.substring(4)).matches("[A-Za-z0-9_-]{43}");
        assertThat(ApiTokenCodec.isWellFormed(token)).isTrue();
    }

    @Test
    void generatedTokensAreUnique() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            assertThat(seen.add(ApiTokenCodec.generate(random))).isTrue();
        }
    }

    @Test
    void hashIsDeterministicLowerHexSha256() {
        // SHA-256("abc") — the FIPS 180-2 test vector
        assertThat(ApiTokenCodec.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        String token = ApiTokenCodec.generate(random);
        assertThat(ApiTokenCodec.hash(token)).isEqualTo(ApiTokenCodec.hash(token)).hasSize(64)
                .doesNotContain(token.substring(4));
    }

    @Test
    void displayPrefixShowsSchemeAndEightCharacters() {
        String token = "jai_ABCDEFGHijklmnop";
        assertThat(ApiTokenCodec.displayPrefix(token)).isEqualTo("jai_ABCDEFGH");
        assertThat(ApiTokenCodec.displayPrefix("jai_x")).isEqualTo("jai_x");
    }

    @Test
    void rejectsForeignOrDegenerateValues() {
        assertThat(ApiTokenCodec.isWellFormed("sk-123")).isFalse();
        assertThat(ApiTokenCodec.isWellFormed("jai_")).isFalse();
        assertThat(ApiTokenCodec.isWellFormed("jai_" + "x".repeat(500))).isFalse();
        assertThat(ApiTokenCodec.isWellFormed("eyJhbGciOiJSUzI1NiJ9.e30.sig")).isFalse();
    }
}
