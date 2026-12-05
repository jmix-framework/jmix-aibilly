package io.jmix.aibilly.entity;

import io.jmix.core.metamodel.datatype.EnumClass;
import org.jspecify.annotations.Nullable;

/**
 * What a content-filter rule does on a match: reject the request (400) or replace the match
 * with a placeholder.
 */
public enum ContentFilterAction implements EnumClass<String> {

    BLOCK("BLOCK"),
    REDACT("REDACT");

    private final String id;

    ContentFilterAction(String id) {
        this.id = id;
    }

    @Override
    public String getId() {
        return id;
    }

    /**
     * @param id stored id
     * @return the constant, or {@code null} if unknown or {@code null}
     */
    @Nullable
    public static ContentFilterAction fromId(@Nullable String id) {
        for (ContentFilterAction value : values()) {
            if (value.getId().equals(id)) {
                return value;
            }
        }
        return null;
    }
}
