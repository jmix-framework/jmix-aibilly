package io.jmix.aibilly.entity;

import io.jmix.core.metamodel.datatype.EnumClass;
import org.jspecify.annotations.Nullable;

/**
 * How the gateway presents an upstream provider's secret: {@code Authorization: Bearer},
 * {@code x-api-key}, or a custom header named on the provider.
 */
public enum UpstreamAuthScheme implements EnumClass<String> {

    BEARER("BEARER"),
    X_API_KEY("X_API_KEY"),
    CUSTOM_HEADER("CUSTOM_HEADER");

    private final String id;

    UpstreamAuthScheme(String id) {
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
    public static UpstreamAuthScheme fromId(@Nullable String id) {
        for (UpstreamAuthScheme value : values()) {
            if (value.getId().equals(id)) {
                return value;
            }
        }
        return null;
    }
}
