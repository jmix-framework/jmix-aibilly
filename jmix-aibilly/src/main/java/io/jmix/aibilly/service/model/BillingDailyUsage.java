package io.jmix.aibilly.service.model;

import io.jmix.core.entity.annotation.JmixGeneratedValue;
import io.jmix.core.entity.annotation.JmixId;
import io.jmix.core.metamodel.annotation.InstanceName;
import io.jmix.core.metamodel.annotation.JmixEntity;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One day of a user's API usage in the billing cabinet's chart. In-memory only — produced
 * per request by {@code BillingReportService}, never stored.
 */
@JmixEntity(name = "aibilly_BillingDailyUsage")
public class BillingDailyUsage {

    @JmixGeneratedValue
    @JmixId
    private UUID id;

    @InstanceName
    private String label;

    private LocalDate day;

    private Long promptTokens;

    private Long completionTokens;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public LocalDate getDay() {
        return day;
    }

    public void setDay(LocalDate day) {
        this.day = day;
    }

    public Long getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(Long promptTokens) {
        this.promptTokens = promptTokens;
    }

    public Long getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(Long completionTokens) {
        this.completionTokens = completionTokens;
    }
}
