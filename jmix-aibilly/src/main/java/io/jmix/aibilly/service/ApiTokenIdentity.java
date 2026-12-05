package io.jmix.aibilly.service;

import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Who a valid API token speaks for — its billing subject: a user (personal token) or a billing
 * application (application token), exactly one of them. Produced by
 * {@link ApiTokenService#authenticate(String)} for the proxy; carries no secret.
 *
 * @param tokenId                    the {@code ApiToken} id
 * @param username                   the owning user ({@code sub}), or {@code null} for an application
 * @param applicationId              the owning application, or {@code null} for a user
 * @param applicationCode            the application's code, for logs and the concurrency key
 * @param applicationConcurrentLimit the application's own concurrency limit, if it has one
 * @param tokenPrefix                the displayable prefix, for logs
 * @param lastUsedAt                 when the token was last marked used, {@code null} if never
 */
public record ApiTokenIdentity(UUID tokenId, @Nullable String username, @Nullable UUID applicationId,
                               @Nullable String applicationCode, @Nullable Integer applicationConcurrentLimit,
                               String tokenPrefix, @Nullable OffsetDateTime lastUsedAt,
                               @Nullable String endUser) {

    /**
     * Longest end-user identifier stored; longer values are cut.
     */
    public static final int END_USER_MAX_LENGTH = 255;

    /**
     * An application's token.
     *
     * @param tokenId          the token id
     * @param applicationId    the application
     * @param applicationCode  its code
     * @param concurrencyLimit its own concurrency limit, or {@code null} for the application default
     * @param tokenPrefix      the displayable prefix
     * @param lastUsedAt       last use, if any
     * @return the identity, without an end user
     */
    public static ApiTokenIdentity ofApplication(UUID tokenId, UUID applicationId, String applicationCode,
                                                 @Nullable Integer concurrencyLimit, String tokenPrefix,
                                                 @Nullable OffsetDateTime lastUsedAt) {
        return new ApiTokenIdentity(tokenId, null, applicationId, applicationCode, concurrencyLimit, tokenPrefix,
                lastUsedAt, null);
    }

    /**
     * Attributes an application's request to the human (or other end user) it is made for. A
     * personal token ignores it: its subject already is the user.
     *
     * @param value the end user the caller named, or {@code null}
     * @return this identity with the trimmed, length-capped end user (applications only)
     */
    public ApiTokenIdentity withEndUser(@Nullable String value) {
        if (applicationId == null) {
            return endUser == null ? this : new ApiTokenIdentity(tokenId, username, null, applicationCode,
                    applicationConcurrentLimit, tokenPrefix, lastUsedAt, null);
        }
        String normalized = normalizeEndUser(value);
        return new ApiTokenIdentity(tokenId, username, applicationId, applicationCode, applicationConcurrentLimit,
                tokenPrefix, lastUsedAt, normalized);
    }

    /**
     * @param value a raw end-user identifier
     * @return it trimmed and cut to {@link #END_USER_MAX_LENGTH}, or {@code null} when blank
     */
    public static @Nullable String normalizeEndUser(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= END_USER_MAX_LENGTH ? trimmed : trimmed.substring(0, END_USER_MAX_LENGTH).strip();
    }

    /**
     * A user's personal token.
     *
     * @param tokenId     the token id
     * @param username    the owner
     * @param tokenPrefix the displayable prefix
     * @param lastUsedAt  last use, if any
     * @return the identity
     */
    public static ApiTokenIdentity ofUser(UUID tokenId, String username, String tokenPrefix,
                                          @Nullable OffsetDateTime lastUsedAt) {
        return new ApiTokenIdentity(tokenId, username, null, null, null, tokenPrefix, lastUsedAt, null);
    }

    /**
     * @return whether the subject is a billing application
     */
    public boolean isApplication() {
        return applicationId != null;
    }

    /**
     * @return a key unique per subject: {@code user:<sub>} or {@code app:<id>}
     */
    public String subjectKey() {
        return applicationId != null ? "app:" + applicationId : "user:" + username;
    }

    /**
     * @return a short label for logs and the security principal: the username or {@code app:<code>}
     */
    public String subjectLabel() {
        return applicationId != null ? "app:" + applicationCode : String.valueOf(username);
    }
}
