package io.jmix.aibilly.entity;

import io.jmix.core.entity.annotation.JmixGeneratedValue;
import io.jmix.core.metamodel.annotation.InstanceName;
import io.jmix.core.metamodel.annotation.JmixEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A billing subject that is not a person: an internal system or service integration calling
 * the model through the metering proxy with an application token ({@code jai_app_...}) that
 * only an administrator can issue. Its usage, quota and concurrency are accounted for
 * separately from any user. Deactivating it makes all its tokens fail with 401.
 */
@JmixEntity
@Entity(name = "aibilly_BillingApplication")
@Table(name = "AIBILLY_BILLING_APPLICATION", indexes = {
        @Index(name = "IDX_AIBILLY_BILLING_APPLICATION_CODE", columnList = "CODE", unique = true)
})
public class BillingApplication {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @InstanceName
    @NotNull
    @Column(name = "NAME", nullable = false, length = 100)
    private String name;

    /**
     * Stable machine identifier, e.g. {@code reporting-service}.
     */
    @NotNull
    @Pattern(regexp = "[a-z0-9][a-z0-9._-]*")
    @Column(name = "CODE", nullable = false, length = 50)
    private String code;

    @Nullable
    @Column(name = "DESCRIPTION", length = 1000)
    private String description;

    /**
     * Who answers for this integration — free text or a username.
     */
    @Nullable
    @Column(name = "RESPONSIBLE_PERSON")
    private String responsiblePerson;

    @NotNull
    @Column(name = "ACTIVE", nullable = false)
    private Boolean active = true;

    /**
     * Monthly token quota (prompt + completion, UTC calendar month); {@code null} = the default
     * application quota from the billing settings, {@code 0} = unlimited.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MONTHLY_TOKEN_QUOTA")
    private Long monthlyTokenQuota;

    /**
     * Concurrent in-flight requests; {@code null} = the default per-subject limit, {@code 0} =
     * unlimited.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MAX_CONCURRENT_REQUESTS")
    private Integer maxConcurrentRequests;

    @CreatedDate
    @Column(name = "CREATED_DATE")
    private OffsetDateTime createdDate;

    @LastModifiedDate
    @Column(name = "LAST_MODIFIED_DATE")
    private OffsetDateTime lastModifiedDate;

    @LastModifiedBy
    @Column(name = "LAST_MODIFIED_BY")
    private String lastModifiedBy;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    @Nullable
    public String getDescription() {
        return description;
    }

    public void setDescription(@Nullable String description) {
        this.description = description;
    }

    @Nullable
    public String getResponsiblePerson() {
        return responsiblePerson;
    }

    public void setResponsiblePerson(@Nullable String responsiblePerson) {
        this.responsiblePerson = responsiblePerson;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    @Nullable
    public Long getMonthlyTokenQuota() {
        return monthlyTokenQuota;
    }

    public void setMonthlyTokenQuota(@Nullable Long monthlyTokenQuota) {
        this.monthlyTokenQuota = monthlyTokenQuota;
    }

    @Nullable
    public Integer getMaxConcurrentRequests() {
        return maxConcurrentRequests;
    }

    public void setMaxConcurrentRequests(@Nullable Integer maxConcurrentRequests) {
        this.maxConcurrentRequests = maxConcurrentRequests;
    }

    public OffsetDateTime getCreatedDate() {
        return createdDate;
    }

    public void setCreatedDate(OffsetDateTime createdDate) {
        this.createdDate = createdDate;
    }

    public OffsetDateTime getLastModifiedDate() {
        return lastModifiedDate;
    }

    public void setLastModifiedDate(OffsetDateTime lastModifiedDate) {
        this.lastModifiedDate = lastModifiedDate;
    }

    public String getLastModifiedBy() {
        return lastModifiedBy;
    }

    public void setLastModifiedBy(String lastModifiedBy) {
        this.lastModifiedBy = lastModifiedBy;
    }
}
