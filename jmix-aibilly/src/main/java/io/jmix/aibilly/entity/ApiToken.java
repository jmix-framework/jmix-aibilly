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
import org.springframework.data.annotation.CreatedDate;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * An API token for the metering LLM proxy ({@code /v1/**} by default). Either a personal token a
 * signed-in user issues for themselves for an external client (a coding agent, an IDE) — owned by
 * {@code username}, an explicit field, not a reference to the application's user entity — or an
 * application token ({@code jai_app_...}) an administrator issues
 * for a {@link BillingApplication}. Exactly one of the two owners is set.
 * <p>
 * Only a SHA-256 {@link #getTokenHash() hash} of the token is stored; the plain value is shown
 * to its owner once, at creation, and is unrecoverable afterwards. {@link #getTokenPrefix()}
 * keeps the first characters so the owner can tell their tokens apart. A token is never
 * deleted by its owner, only {@link #getRevoked() revoked}, so the usage rows that reference it
 * keep their per-token breakdown.
 */
@JmixEntity
@Entity(name = "aibilly_ApiToken")
@Table(name = "AIBILLY_API_TOKEN", indexes = {
        @Index(name = "IDX_AIBILLY_API_TOKEN_USERNAME", columnList = "USERNAME"),
        @Index(name = "IDX_AIBILLY_API_TOKEN_APPLICATION", columnList = "APPLICATION_ID"),
        @Index(name = "IDX_AIBILLY_API_TOKEN_TOKEN_HASH", columnList = "TOKEN_HASH", unique = true)
})
public class ApiToken {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    /**
     * The owning user ({@code sub}); {@code null} for an application token.
     */
    @Nullable
    @Column(name = "USERNAME")
    private String username;

    /**
     * The owning application; {@code null} for a user's personal token. Exactly one of
     * {@code username} / {@code application} is set.
     */
    @Nullable
    @JoinColumn(name = "APPLICATION_ID")
    @ManyToOne(fetch = FetchType.LAZY)
    private BillingApplication application;

    @InstanceName
    @NotNull
    @Column(name = "NAME", nullable = false, length = 100)
    private String name;

    /**
     * The first characters of the plain token (scheme prefix included), safe to display.
     */
    @NotNull
    @Column(name = "TOKEN_PREFIX", nullable = false, length = 20)
    private String tokenPrefix;

    /**
     * Lower-case hex SHA-256 of the plain token — the only form of the secret that is stored.
     */
    @NotNull
    @Column(name = "TOKEN_HASH", nullable = false, length = 64)
    private String tokenHash;

    @CreatedDate
    @Column(name = "CREATED_DATE")
    private OffsetDateTime createdDate;

    @Nullable
    @Column(name = "LAST_USED_AT")
    private OffsetDateTime lastUsedAt;

    /**
     * When the token stops authenticating; {@code null} means it never expires.
     */
    @Nullable
    @Column(name = "EXPIRES_AT")
    private OffsetDateTime expiresAt;

    @NotNull
    @Column(name = "REVOKED", nullable = false)
    private Boolean revoked = false;

    @Nullable
    @Column(name = "REVOKED_AT")
    private OffsetDateTime revokedAt;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getTokenPrefix() {
        return tokenPrefix;
    }

    public void setTokenPrefix(String tokenPrefix) {
        this.tokenPrefix = tokenPrefix;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public void setTokenHash(String tokenHash) {
        this.tokenHash = tokenHash;
    }

    public OffsetDateTime getCreatedDate() {
        return createdDate;
    }

    public void setCreatedDate(OffsetDateTime createdDate) {
        this.createdDate = createdDate;
    }

    @Nullable
    public OffsetDateTime getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(@Nullable OffsetDateTime lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }

    @Nullable
    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(@Nullable OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Boolean getRevoked() {
        return revoked;
    }

    public void setRevoked(Boolean revoked) {
        this.revoked = revoked;
    }

    @Nullable
    public OffsetDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(@Nullable OffsetDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }
}
