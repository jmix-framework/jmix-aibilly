package io.jmix.aibilly.service.model;

import io.jmix.core.entity.annotation.JmixGeneratedValue;
import io.jmix.core.entity.annotation.JmixId;
import io.jmix.core.metamodel.annotation.InstanceName;
import io.jmix.core.metamodel.annotation.JmixEntity;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One billing subject's API usage totals for a month — a user or an application — for the
 * administrator's usage screen. In-memory only, produced per request by
 * {@code BillingReportService}. {@code quota} is the quota in force now ({@code 0} = unlimited);
 * {@code cost} sums each model's tokens at that model's price.
 */
@JmixEntity(name = "aibilly_BillingSubjectUsage")
public class BillingSubjectUsage {

    @JmixGeneratedValue
    @JmixId
    private UUID id;

    private String subjectType;

    /**
     * The username, or the application's name.
     */
    @InstanceName
    private String subject;

    /**
     * The username again, or the application's code.
     */
    private String subjectCode;

    /**
     * The application's id for an application subject, else {@code null}; selects the
     * application's per-end-user breakdown.
     */
    private UUID applicationId;

    private Long requests;

    private Long promptTokens;

    private Long completionTokens;

    private Long totalTokens;

    private Long quota;

    private BigDecimal cost;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public BillingSubjectType getSubjectType() {
        return BillingSubjectType.fromId(subjectType);
    }

    public void setSubjectType(BillingSubjectType subjectType) {
        this.subjectType = subjectType == null ? null : subjectType.getId();
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getSubjectCode() {
        return subjectCode;
    }

    public void setSubjectCode(String subjectCode) {
        this.subjectCode = subjectCode;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public void setApplicationId(UUID applicationId) {
        this.applicationId = applicationId;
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

    public Long getQuota() {
        return quota;
    }

    public void setQuota(Long quota) {
        this.quota = quota;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public void setCost(BigDecimal cost) {
        this.cost = cost;
    }
}
