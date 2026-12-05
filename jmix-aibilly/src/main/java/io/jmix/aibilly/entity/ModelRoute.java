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
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * Maps a model id clients send (and {@code /v1/models} lists) to an {@link UpstreamProvider} and
 * the upstream's real model name. {@code exposedModel = "*"} is the catch-all route for any model
 * no other route names (the request's model is then passed on unchanged unless
 * {@code upstreamModel} is set). The guards can be tightened per route.
 */
@JmixEntity
@Entity(name = "aibilly_ModelRoute")
@Table(name = "AIBILLY_MODEL_ROUTE", indexes = {
        @Index(name = "IDX_AIBILLY_MODEL_ROUTE_EXPOSED_MODEL", columnList = "EXPOSED_MODEL", unique = true),
        @Index(name = "IDX_AIBILLY_MODEL_ROUTE_UPSTREAM", columnList = "UPSTREAM_ID")
})
public class ModelRoute {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @InstanceName
    @NotNull
    @Column(name = "EXPOSED_MODEL", nullable = false, length = 255)
    private String exposedModel;

    @NotNull
    @JoinColumn(name = "UPSTREAM_ID", nullable = false)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private UpstreamProvider upstream;

    /**
     * Model name sent upstream; blank = the requested name unchanged.
     */
    @Nullable
    @Column(name = "UPSTREAM_MODEL", length = 255)
    private String upstreamModel;

    @NotNull
    @Column(name = "ACTIVE", nullable = false)
    private Boolean active = true;

    @Nullable
    @Column(name = "DESCRIPTION", length = 500)
    private String description;

    /**
     * Output cap for this route; {@code null} = the central cap.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MAX_OUTPUT_TOKENS")
    private Long maxOutputTokens;

    /**
     * In-flight requests on this route across all subjects; {@code null}/0 = no route limit.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MAX_CONCURRENT_REQUESTS")
    private Integer maxConcurrentRequests;

    /**
     * Loop guard for this route; {@code null} = the central switch.
     */
    @Nullable
    @Column(name = "LOOP_GUARD_ENABLED")
    private Boolean loopGuardEnabled;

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

    public String getExposedModel() {
        return exposedModel;
    }

    public void setExposedModel(String exposedModel) {
        this.exposedModel = exposedModel;
    }

    public UpstreamProvider getUpstream() {
        return upstream;
    }

    public void setUpstream(UpstreamProvider upstream) {
        this.upstream = upstream;
    }

    @Nullable
    public String getUpstreamModel() {
        return upstreamModel;
    }

    public void setUpstreamModel(@Nullable String upstreamModel) {
        this.upstreamModel = upstreamModel;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    @Nullable
    public String getDescription() {
        return description;
    }

    public void setDescription(@Nullable String description) {
        this.description = description;
    }

    @Nullable
    public Long getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public void setMaxOutputTokens(@Nullable Long maxOutputTokens) {
        this.maxOutputTokens = maxOutputTokens;
    }

    @Nullable
    public Integer getMaxConcurrentRequests() {
        return maxConcurrentRequests;
    }

    public void setMaxConcurrentRequests(@Nullable Integer maxConcurrentRequests) {
        this.maxConcurrentRequests = maxConcurrentRequests;
    }

    @Nullable
    public Boolean getLoopGuardEnabled() {
        return loopGuardEnabled;
    }

    public void setLoopGuardEnabled(@Nullable Boolean loopGuardEnabled) {
        this.loopGuardEnabled = loopGuardEnabled;
    }

}
