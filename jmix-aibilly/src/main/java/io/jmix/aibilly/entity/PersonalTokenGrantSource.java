package io.jmix.aibilly.entity;

import io.jmix.core.metamodel.datatype.EnumClass;
import org.jspecify.annotations.Nullable;

/**
 * Where a {@link PersonalTokenGrant} comes from. A user is entitled to personal API tokens while
 * at least one source grants it; each source is added and removed on its own.
 */
public enum PersonalTokenGrantSource implements EnumClass<String> {

    /**
     * An administrator granted it in the application. Removed only by an administrator; the
     * removal stops the user's tokens on their next request.
     */
    ADMIN("ADMIN"),
    /**
     * The user's authorities carry the personal-token role ({@code jmix.aibilly.personal-token-role},
     * default {@code personal-api-tokens}) — typically assigned by an identity provider. Recorded at
     * each interactive sign-in and removed at the first sign-in without the role.
     */
    IDP("IDP");

    private final String id;

    PersonalTokenGrantSource(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    /**
     * Resolves an enum constant by its stable id.
     *
     * @param id the stored id
     * @return the matching constant, or {@code null} if none matches
     */
    @Nullable
    public static PersonalTokenGrantSource fromId(String id) {
        for (PersonalTokenGrantSource source : PersonalTokenGrantSource.values()) {
            if (source.getId().equals(id)) {
                return source;
            }
        }
        return null;
    }
}
