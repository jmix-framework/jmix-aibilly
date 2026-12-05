package io.jmix.aibilly.entity;

import io.jmix.core.metamodel.datatype.EnumClass;
import org.jspecify.annotations.Nullable;

/**
 * Which wire dialects an upstream provider speaks: OpenAI ({@code /v1/chat/completions},
 * {@code /v1/completions}), Anthropic ({@code /v1/messages}) or both.
 */
public enum UpstreamApiStyle implements EnumClass<String> {

    OPENAI("OPENAI"),
    ANTHROPIC("ANTHROPIC"),
    BOTH("BOTH");

    private final String id;

    UpstreamApiStyle(String id) {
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
    public static UpstreamApiStyle fromId(@Nullable String id) {
        for (UpstreamApiStyle value : values()) {
            if (value.getId().equals(id)) {
                return value;
            }
        }
        return null;
    }
}
