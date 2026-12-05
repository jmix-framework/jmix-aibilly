package io.jmix.aibilly.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * The format of a personal API token and the only transformations applied to it: minting a
 * fresh {@code jai_<random>} value, hashing it for storage and lookup, and cutting the short
 * prefix that is safe to display. Pure functions; no Spring, no state beyond the random source.
 * <p>
 * The random part is 32 bytes from {@link SecureRandom}, base64url without padding (43
 * characters), so a token carries 256 bits of entropy. With that much entropy a plain,
 * unsalted SHA-256 is the right storage hash: it is deterministic (the lookup is by hash, one
 * indexed equality), and brute-forcing a 256-bit secret is not a threat a slow KDF would add
 * anything against.
 */
public final class ApiTokenCodec {

    /**
     * Scheme prefix of every token this application issues.
     */
    public static final String SCHEME_PREFIX = "jai_";

    /**
     * Scheme prefix of application tokens (issued by an administrator for a billing application).
     */
    public static final String APPLICATION_SCHEME_PREFIX = "jai_app_";

    /**
     * Length of the displayed prefix of a user token: the scheme plus the first 8 random
     * characters (an application token shows its longer scheme plus 8).
     */
    public static final int DISPLAY_PREFIX_LENGTH = SCHEME_PREFIX.length() + 8;

    private static final int RANDOM_BYTES = 32;
    private static final int MAX_TOKEN_LENGTH = 200;

    private ApiTokenCodec() {
    }

    /**
     * Mints a new plain token.
     *
     * @param random the entropy source
     * @return a fresh {@code jai_<43 base64url chars>} token
     */
    public static String generate(SecureRandom random) {
        return SCHEME_PREFIX + randomPart(random);
    }

    /**
     * Mints a new plain application token.
     *
     * @param random the entropy source
     * @return a fresh {@code jai_app_<43 base64url chars>} token
     */
    public static String generateApplication(SecureRandom random) {
        return APPLICATION_SCHEME_PREFIX + randomPart(random);
    }

    private static String randomPart(SecureRandom random) {
        byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Hashes a plain token for storage and lookup.
     *
     * @param plainToken the token as the client presents it
     * @return lower-case hex SHA-256 (64 characters)
     */
    public static String hash(String plainToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(plainToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * Cuts the prefix shown in the cabinet so the owner can tell tokens apart.
     *
     * @param plainToken the token
     * @return its first {@link #DISPLAY_PREFIX_LENGTH} characters
     */
    public static String displayPrefix(String plainToken) {
        int length = (plainToken.startsWith(APPLICATION_SCHEME_PREFIX) ? APPLICATION_SCHEME_PREFIX : SCHEME_PREFIX)
                .length() + 8;
        return plainToken.length() <= length ? plainToken : plainToken.substring(0, length);
    }

    /**
     * Cheap syntactic pre-check before any database lookup: the scheme prefix and a sane length.
     * A value failing it cannot be a token this application issued.
     *
     * @param candidate the value presented by a client
     * @return whether it is worth looking up
     */
    public static boolean isWellFormed(String candidate) {
        return candidate.startsWith(SCHEME_PREFIX)
                && candidate.length() > SCHEME_PREFIX.length()
                && candidate.length() <= MAX_TOKEN_LENGTH;
    }
}
