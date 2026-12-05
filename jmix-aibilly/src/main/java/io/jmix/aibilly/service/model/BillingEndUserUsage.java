package io.jmix.aibilly.service.model;

import io.jmix.core.entity.annotation.JmixGeneratedValue;
import io.jmix.core.entity.annotation.JmixId;
import io.jmix.core.metamodel.annotation.InstanceName;
import io.jmix.core.metamodel.annotation.JmixEntity;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One end user's share of an application's API usage for a month, for the administrator's
 * per-application breakdown. In-memory only, produced per request by
 * {@code BillingReportService}. {@code endUser} is what the application's caller attributed the
 * requests to ({@code X-Aibilly-End-User} header or the body's {@code user}); {@code null} groups
 * the requests that named nobody. {@code cost} is priced like {@link BillingSubjectUsage#getCost()}.
 */
@JmixEntity(name = "aibilly_BillingEndUserUsage")
public class BillingEndUserUsage {

    @JmixGeneratedValue
    @JmixId
    private UUID id;

    @InstanceName
    private @Nullable String endUser;

    private Long requests;

    private Long promptTokens;

    private Long completionTokens;

    private Long totalTokens;

    private BigDecimal cost;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public @Nullable String getEndUser() {
        return endUser;
    }

    public void setEndUser(@Nullable String endUser) {
        this.endUser = endUser;
    }

    public Long getRequests() {
        return requests;
    }

    public void setRequests(Long requests) {
        this.requests = requests;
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

    public Long getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Long totalTokens) {
        this.totalTokens = totalTokens;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public void setCost(BigDecimal cost) {
        this.cost = cost;
    }
}
