package io.jmix.aibilly.entity;

import io.jmix.appsettings.defaults.AppSettingsDefault;
import io.jmix.appsettings.defaults.AppSettingsDefaultBoolean;
import io.jmix.appsettings.defaults.AppSettingsDefaultInt;
import io.jmix.appsettings.defaults.AppSettingsDefaultLong;
import io.jmix.appsettings.entity.AppSettingsEntity;
import io.jmix.core.metamodel.annotation.JmixEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * Runtime-editable prices and the default quota of the LLM billing proxy, edited by an
 * administrator on the built-in Application settings screen (jmix-appsettings). A single
 * global row (see {@link AppSettingsEntity}).
 * <p>
 * Prices are per one million tokens, in {@link #getCurrency() currency}; the cost shown in
 * the cabinet is an <em>estimate</em> computed from the current prices, not a stored charge.
 * {@link #getDefaultMonthlyTokenQuota()} caps prompt + completion tokens per user per
 * calendar month (UTC); {@code 0} means unlimited. An {@link ApiQuotaOverride} replaces it
 * for one user.
 * <p>
 * It also holds the proxy's protections against a stuck or looping local model: the output
 * token cap, the streamed-answer loop guard and the concurrency limits.
 */
@JmixEntity
@Entity(name = "aibilly_BillingSettings")
@Table(name = "AIBILLY_BILLING_SETTINGS")
public class BillingSettings extends AppSettingsEntity {

    @AppSettingsDefault("0")
    @Column(name = "PROMPT_PRICE_PER_MILLION", precision = 19, scale = 6)
    private BigDecimal promptPricePerMillion;

    @AppSettingsDefault("0")
    @Column(name = "COMPLETION_PRICE_PER_MILLION", precision = 19, scale = 6)
    private BigDecimal completionPricePerMillion;

    @AppSettingsDefault("USD")
    @Column(name = "CURRENCY", length = 10)
    private String currency;

    @AppSettingsDefaultLong(0L)
    @Column(name = "DEFAULT_MONTHLY_TOKEN_QUOTA")
    private Long defaultMonthlyTokenQuota;

    /**
     * Default monthly token quota of an application without its own; {@code 0} = unlimited.
     */
    @AppSettingsDefaultLong(0L)
    @Column(name = "DEFAULT_APP_MONTHLY_TOKEN_QUOTA")
    private Long defaultApplicationMonthlyTokenQuota;

    /**
     * Upstream idle timeout in seconds (silence before the headers or between body reads);
     * {@code 0} = the deployment default {@code jmix.aibilly.upstream.request-timeout}.
     */
    @AppSettingsDefaultInt(0)
    @Column(name = "UPSTREAM_TIMEOUT_SECONDS")
    private Integer upstreamTimeoutSeconds;

    /**
     * Internal hosts and networks the content filter redacts: comma-separated host globs
     * ({@code *.corp}) and IPv4 CIDRs ({@code 10.0.0.0/8}).
     */
    @AppSettingsDefault("10.0.0.0/8,172.16.0.0/12,192.168.0.0/16")
    @Column(name = "INTERNAL_HOST_PATTERNS", length = 2000)
    private String internalHostPatterns;

    /**
     * Cap on output tokens per request ({@code max_tokens} / {@code max_completion_tokens}); a
     * request asking for more, or for nothing, is clamped to it. {@code 0} = no cap.
     */
    @AppSettingsDefaultLong(16384L)
    @Column(name = "MAX_OUTPUT_TOKENS")
    private Long maxOutputTokens;

    /**
     * Whether streamed answers are watched for a repeating loop and cut off.
     */
    @AppSettingsDefaultBoolean(true)
    @Column(name = "LOOP_GUARD_ENABLED")
    private Boolean loopGuardEnabled;

    /**
     * Length (characters) of the answer tail the loop guard looks for earlier in the answer.
     */
    @AppSettingsDefaultInt(400)
    @Column(name = "LOOP_GUARD_TAIL_CHARS")
    private Integer loopGuardTailChars;

    /**
     * How many earlier occurrences of that tail make the answer a loop.
     */
    @AppSettingsDefaultInt(3)
    @Column(name = "LOOP_GUARD_MIN_REPEATS")
    private Integer loopGuardMinRepeats;

    /**
     * Concurrent in-flight proxy requests allowed per user (personal tokens); {@code 0} = unlimited.
     */
    @AppSettingsDefaultInt(1)
    @Column(name = "MAX_CONCURRENT_PER_SUBJECT")
    private Integer maxConcurrentPerSubject;

    /**
     * Concurrent in-flight proxy requests allowed per application that has no limit of its own
     * ({@code BillingApplication.maxConcurrentRequests}); {@code 0} = unlimited. Higher than the
     * per-user default because one application serves many end users.
     */
    @AppSettingsDefaultInt(4)
    @Column(name = "MAX_CONCURRENT_PER_APPLICATION")
    private Integer maxConcurrentPerApplication;

    /**
     * Concurrent in-flight proxy requests allowed across all subjects; {@code 0} = unlimited.
     */
    @AppSettingsDefaultInt(8)
    @Column(name = "MAX_CONCURRENT_GLOBAL")
    private Integer maxConcurrentGlobal;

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

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Long getDefaultMonthlyTokenQuota() {
        return defaultMonthlyTokenQuota;
    }

    public void setDefaultMonthlyTokenQuota(Long defaultMonthlyTokenQuota) {
        this.defaultMonthlyTokenQuota = defaultMonthlyTokenQuota;
    }

    public Long getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public void setMaxOutputTokens(Long maxOutputTokens) {
        this.maxOutputTokens = maxOutputTokens;
    }

    public Boolean getLoopGuardEnabled() {
        return loopGuardEnabled;
    }

    public void setLoopGuardEnabled(Boolean loopGuardEnabled) {
        this.loopGuardEnabled = loopGuardEnabled;
    }

    public Integer getLoopGuardTailChars() {
        return loopGuardTailChars;
    }

    public void setLoopGuardTailChars(Integer loopGuardTailChars) {
        this.loopGuardTailChars = loopGuardTailChars;
    }

    public Integer getLoopGuardMinRepeats() {
        return loopGuardMinRepeats;
    }

    public void setLoopGuardMinRepeats(Integer loopGuardMinRepeats) {
        this.loopGuardMinRepeats = loopGuardMinRepeats;
    }

    public Integer getMaxConcurrentPerSubject() {
        return maxConcurrentPerSubject;
    }

    public void setMaxConcurrentPerSubject(Integer maxConcurrentPerSubject) {
        this.maxConcurrentPerSubject = maxConcurrentPerSubject;
    }

    public Long getDefaultApplicationMonthlyTokenQuota() {
        return defaultApplicationMonthlyTokenQuota;
    }

    public void setDefaultApplicationMonthlyTokenQuota(Long defaultApplicationMonthlyTokenQuota) {
        this.defaultApplicationMonthlyTokenQuota = defaultApplicationMonthlyTokenQuota;
    }

    public String getInternalHostPatterns() {
        return internalHostPatterns;
    }

    public void setInternalHostPatterns(String internalHostPatterns) {
        this.internalHostPatterns = internalHostPatterns;
    }

    public Integer getUpstreamTimeoutSeconds() {
        return upstreamTimeoutSeconds;
    }

    public void setUpstreamTimeoutSeconds(Integer upstreamTimeoutSeconds) {
        this.upstreamTimeoutSeconds = upstreamTimeoutSeconds;
    }

    public Integer getMaxConcurrentPerApplication() {
        return maxConcurrentPerApplication;
    }

    public void setMaxConcurrentPerApplication(Integer maxConcurrentPerApplication) {
        this.maxConcurrentPerApplication = maxConcurrentPerApplication;
    }

    public Integer getMaxConcurrentGlobal() {
        return maxConcurrentGlobal;
    }

    public void setMaxConcurrentGlobal(Integer maxConcurrentGlobal) {
        this.maxConcurrentGlobal = maxConcurrentGlobal;
    }
}
