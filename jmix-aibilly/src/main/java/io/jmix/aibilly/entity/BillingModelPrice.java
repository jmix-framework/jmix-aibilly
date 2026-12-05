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
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A per-model price override, keyed by the model name the client requested (the upstream may
 * serve several models or aliases). Replaces the default prices of {@link BillingSettings} for
 * usage rows of that model; same currency.
 */
@JmixEntity
@Entity(name = "aibilly_BillingModelPrice")
@Table(name = "AIBILLY_BILLING_MODEL_PRICE", indexes = {
        @Index(name = "IDX_AIBILLY_BILLING_MODEL_PRICE_MODEL", columnList = "MODEL", unique = true)
})
public class BillingModelPrice {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @InstanceName
    @NotNull
    @Column(name = "MODEL", nullable = false)
    private String model;

    @NotNull
    @PositiveOrZero
    @Column(name = "PROMPT_PRICE_PER_MILLION", nullable = false, precision = 19, scale = 6)
    private BigDecimal promptPricePerMillion = BigDecimal.ZERO;

    @NotNull
    @PositiveOrZero
    @Column(name = "COMPLETION_PRICE_PER_MILLION", nullable = false, precision = 19, scale = 6)
    private BigDecimal completionPricePerMillion = BigDecimal.ZERO;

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

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public BigDecimal getPromptPricePerMillion() {
        return promptPricePerMillion;
    }

    public void setPromptPricePerMillion(BigDecimal promptPricePerMillion) {
        this.promptPricePerMillion = promptPricePerMillion;
    }

    public BigDecimal getCompletionPricePerMillion() {
        return completionPricePerMillion;
    }

    public void setCompletionPricePerMillion(BigDecimal completionPricePerMillion) {
        this.completionPricePerMillion = completionPricePerMillion;
    }
}
