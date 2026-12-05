package io.jmix.aibilly.service.model;

import io.jmix.core.metamodel.datatype.EnumClass;
import org.jspecify.annotations.Nullable;

/**
 * Who a metered request is billed to: a person (personal token) or a billing application
 * (application token). A read-model enum — nothing persists it.
 */
public enum BillingSubjectType implements EnumClass<String> {

    USER("USER"),
    APPLICATION("APPLICATION");

    private final String id;

    BillingSubjectType(String id) {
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
    public static BillingSubjectType fromId(@Nullable String id) {
        for (BillingSubjectType type : values()) {
            if (type.getId().equals(id)) {
                return type;
            }
        }
        return null;
    }
}
