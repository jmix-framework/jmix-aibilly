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
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Entitles {@code username} to issue and use personal API tokens for the metering LLM proxy —
 * the {@code personal-api-tokens} role ({@code PersonalApiTokenRole}), which no role
 * includes. One row per user and {@link PersonalTokenGrantSource source}: an administrator's
 * grant in the application, or the identity provider's role recorded at login. A user is
 * entitled while any row exists; the proxy checks this on every request, so a personal token
 * stops working as soon as its owner's last grant is gone. Application tokens are not affected.
 */
@JmixEntity
@Entity(name = "aibilly_PersonalTokenGrant")
@Table(name = "AIBILLY_PERSONAL_TOKEN_GRANT", indexes = {
        @Index(name = "IDX_AIBILLY_PERSONAL_TOKEN_GRANT_USER_SOURCE", columnList = "USERNAME, SOURCE", unique = true)
})
public class PersonalTokenGrant {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @InstanceName
    @NotNull
    @Column(name = "USERNAME", nullable = false)
    private String username;

    @NotNull
    @Column(name = "SOURCE", nullable = false, length = 10)
    private String source;

    @Nullable
    @Column(name = "NOTE", length = 500)
    private String note;

    @CreatedDate
    @Column(name = "CREATED_DATE")
    private OffsetDateTime createdDate;

    @CreatedBy
    @Column(name = "CREATED_BY")
    private String createdBy;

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

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    @Nullable
    public PersonalTokenGrantSource getSource() {
        return source == null ? null : PersonalTokenGrantSource.fromId(source);
    }

    public void setSource(PersonalTokenGrantSource source) {
        this.source = source == null ? null : source.getId();
    }

    @Nullable
    public String getNote() {
        return note;
    }

    public void setNote(@Nullable String note) {
        this.note = note;
    }

    public OffsetDateTime getCreatedDate() {
        return createdDate;
    }

    public void setCreatedDate(OffsetDateTime createdDate) {
        this.createdDate = createdDate;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }
}
