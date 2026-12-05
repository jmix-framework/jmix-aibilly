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

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A billing subject's access to an {@link UpstreamProvider} (optionally one {@link ModelRoute} of
 * it): a grant (required for an external provider), a denial ({@code denied}), and/or monthly
 * quotas in tokens and in cost for that subject on that provider. The subject is a user
 * ({@code username}) or a {@link BillingApplication} — exactly one.
 */
@JmixEntity
@Entity(name = "aibilly_UpstreamAccess")
@Table(name = "AIBILLY_UPSTREAM_ACCESS", indexes = {
        @Index(name = "IDX_AIBILLY_UPSTREAM_ACCESS_USERNAME", columnList = "USERNAME"),
        @Index(name = "IDX_AIBILLY_UPSTREAM_ACCESS_APPLICATION", columnList = "APPLICATION_ID"),
        @Index(name = "IDX_AIBILLY_UPSTREAM_ACCESS_UPSTREAM", columnList = "UPSTREAM_ID"),
        @Index(name = "IDX_AIBILLY_UPSTREAM_ACCESS_ROUTE", columnList = "ROUTE_ID")
})
public class UpstreamAccess {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @InstanceName
    @Nullable
    @Column(name = "USERNAME", length = 255)
    private String username;

    @Nullable
    @JoinColumn(name = "APPLICATION_ID")
    @ManyToOne(fetch = FetchType.LAZY)
    private BillingApplication application;

    @NotNull
    @JoinColumn(name = "UPSTREAM_ID", nullable = false)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private UpstreamProvider upstream;

    /**
     * Only this route of the provider; {@code null} = all its routes.
     */
    @Nullable
    @JoinColumn(name = "ROUTE_ID")
    @ManyToOne(fetch = FetchType.LAZY)
    private ModelRoute route;

    @NotNull
    @Column(name = "DENIED", nullable = false)
    private Boolean denied = false;

    /**
     * Tokens per UTC month on this provider; {@code null}/0 = no per-provider token quota.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MONTHLY_TOKEN_QUOTA")
    private Long monthlyTokenQuota;

    /**
     * Cost per UTC month on this provider; {@code null}/0 = no per-provider cost quota.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MONTHLY_COST_QUOTA", precision = 19, scale = 6)
    private BigDecimal monthlyCostQuota;

    @Nullable
    @Column(name = "NOTE", length = 500)
    private String note;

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

    @Nullable
    public String getUsername() {
        return username;
    }

    public void setUsername(@Nullable String username) {
        this.username = username;
    }

    @Nullable
    public BillingApplication getApplication() {
        return application;
    }

    public void setApplication(@Nullable BillingApplication application) {
        this.application = application;
    }

    public UpstreamProvider getUpstream() {
        return upstream;
    }

    public void setUpstream(UpstreamProvider upstream) {
        this.upstream = upstream;
    }

    @Nullable
    public ModelRoute getRoute() {
        return route;
    }

    public void setRoute(@Nullable ModelRoute route) {
        this.route = route;
    }

    public Boolean getDenied() {
        return denied;
    }

    public void setDenied(Boolean denied) {
        this.denied = denied;
    }

    @Nullable
    public Long getMonthlyTokenQuota() {
        return monthlyTokenQuota;
    }

    public void setMonthlyTokenQuota(@Nullable Long monthlyTokenQuota) {
        this.monthlyTokenQuota = monthlyTokenQuota;
    }

    @Nullable
    public BigDecimal getMonthlyCostQuota() {
        return monthlyCostQuota;
    }

    public void setMonthlyCostQuota(@Nullable BigDecimal monthlyCostQuota) {
        this.monthlyCostQuota = monthlyCostQuota;
    }

    @Nullable
    public String getNote() {
        return note;
    }

    public void setNote(@Nullable String note) {
        this.note = note;
    }

}
