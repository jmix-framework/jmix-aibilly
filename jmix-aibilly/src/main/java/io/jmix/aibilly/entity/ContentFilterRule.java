package io.jmix.aibilly.entity;

import io.jmix.core.entity.annotation.JmixGeneratedValue;
import io.jmix.core.metamodel.annotation.InstanceName;
import io.jmix.core.metamodel.annotation.JmixEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * An administrator's content-filter (DLP) rule: a regular expression and what to do on a match —
 * reject the request or redact the match. Applies to the request content sent to every filtered
 * provider ({@code upstream} empty) or to one provider, and with {@code applyToResponse} also
 * redacts responses of external providers that have the response filter on. Complements the
 * built-in rule set. Hits are logged and counted by rule code — never the matched text.
 */
@JmixEntity
@Entity(name = "aibilly_ContentFilterRule")
@Table(name = "AIBILLY_CONTENT_FILTER_RULE", indexes = {
        @Index(name = "IDX_AIBILLY_CONTENT_FILTER_RULE_CODE", columnList = "CODE", unique = true)
})
public class ContentFilterRule {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @InstanceName
    @NotNull
    @Column(name = "CODE", nullable = false, length = 100)
    private String code;

    @Nullable
    @Column(name = "NAME", length = 255)
    private String name;

    @NotNull
    @Column(name = "RULE_PATTERN", nullable = false, length = 2000)
    private String pattern;

    @NotNull
    @Column(name = "FILTER_ACTION", nullable = false, length = 50)
    private String action = "REDACT";

    /**
     * Replacement text; empty = {@code [REDACTED:<code>]}.
     */
    @Nullable
    @Column(name = "PLACEHOLDER", length = 100)
    private String placeholder;

    @Nullable
    @JoinColumn(name = "UPSTREAM_ID")
    @ManyToOne(fetch = FetchType.LAZY)
    private UpstreamProvider upstream;

    @NotNull
    @Column(name = "APPLY_TO_RESPONSE", nullable = false)
    private Boolean applyToResponse = false;

    @NotNull
    @Column(name = "ACTIVE", nullable = false)
    private Boolean active = true;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    @Nullable
    public String getName() {
        return name;
    }

    public void setName(@Nullable String name) {
        this.name = name;
    }

    public String getPattern() {
        return pattern;
    }

    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    public ContentFilterAction getAction() {
        return ContentFilterAction.fromId(action);
    }

    public void setAction(ContentFilterAction action) {
        this.action = action == null ? null : action.getId();
    }

    @Nullable
    public String getPlaceholder() {
        return placeholder;
    }

    public void setPlaceholder(@Nullable String placeholder) {
        this.placeholder = placeholder;
    }

    @Nullable
    public UpstreamProvider getUpstream() {
        return upstream;
    }

    public void setUpstream(@Nullable UpstreamProvider upstream) {
        this.upstream = upstream;
    }

    public Boolean getApplyToResponse() {
        return applyToResponse;
    }

    public void setApplyToResponse(Boolean applyToResponse) {
        this.applyToResponse = applyToResponse;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

}
