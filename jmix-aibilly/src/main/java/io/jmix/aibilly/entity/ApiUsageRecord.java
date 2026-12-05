package io.jmix.aibilly.entity;

import io.jmix.core.entity.annotation.JmixGeneratedValue;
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

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One metered request through the LLM billing proxy: who (token + its subject — the owner's
 * {@code username} or the {@link BillingApplication}, exactly one of them), what (model, endpoint), how much (prompt/completion tokens) and how it
 * ended (status, duration, streamed, client-cancelled). Written only by the proxy's usage
 * recorder, never by a user. Carries <b>no message content</b> — neither prompt nor answer.
 * <p>
 * {@link #getUsageReported()} tells whether the upstream reported the token counts itself;
 * {@code false} marks a row whose counts were estimated (a stream cut off before its final
 * usage chunk) or are unknown.
 */
@JmixEntity
@Entity(name = "aibilly_ApiUsageRecord")
@Table(name = "AIBILLY_API_USAGE_RECORD", indexes = {
        @Index(name = "IDX_AIBILLY_API_USAGE_RECORD_USERNAME_TIME", columnList = "USERNAME, REQUESTED_AT"),
        @Index(name = "IDX_AIBILLY_API_USAGE_RECORD_TOKEN", columnList = "TOKEN_ID"),
        @Index(name = "IDX_AIBILLY_API_USAGE_RECORD_APP_TIME", columnList = "APPLICATION_ID, REQUESTED_AT"),
        @Index(name = "IDX_AIBILLY_API_USAGE_RECORD_TIME", columnList = "REQUESTED_AT"),
        @Index(name = "IDX_AIBILLY_API_USAGE_RECORD_UPSTREAM_TIME", columnList = "UPSTREAM_ID, REQUESTED_AT")
})
public class ApiUsageRecord {

    @JmixGeneratedValue
    @Column(name = "ID", nullable = false)
    @Id
    private UUID id;

    @Version
    @Column(name = "VERSION", nullable = false)
    private Integer version;

    @NotNull
    @JoinColumn(name = "TOKEN_ID", nullable = false)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private ApiToken token;

    /**
     * The user billed ({@code sub}); {@code null} when the subject is an application.
     */
    @Nullable
    @Column(name = "USERNAME")
    private String username;

    /**
     * The application billed; {@code null} when the subject is a user.
     */
    @Nullable
    @JoinColumn(name = "APPLICATION_ID")
    @ManyToOne(fetch = FetchType.LAZY)
    private BillingApplication application;

    /**
     * When the proxy received the request (not when it finished).
     */
    /**
     * The upstream provider the request was routed to; {@code null} when it was refused before
     * routing (unknown token path, too large, unknown model).
     */
    @Nullable
    @JoinColumn(name = "UPSTREAM_ID")
    @ManyToOne(fetch = FetchType.LAZY)
    private UpstreamProvider upstream;

    /**
     * Cost recorded at request time (model price, else provider price, else central price) —
     * what monthly cost quotas and provider budgets are measured in.
     */
    @NotNull
    @Column(name = "COST", nullable = false, precision = 19, scale = 6)
    private BigDecimal cost = BigDecimal.ZERO;

    /**
     * How many content-filter matches were redacted in the request (blocked requests are
     * refused with status 400). Counts only — never the matched text.
     */
    /**
     * The end user an application's caller attributed the request to (header or body field);
     * always {@code null} for personal tokens. Never used as a metric tag.
     */
    @Nullable
    @Column(name = "END_USER", length = 255)
    private String endUser;

    @NotNull
    @Column(name = "CONTENT_FILTER_HITS", nullable = false)
    private Integer contentFilterHits = 0;

    @NotNull
    @Column(name = "REQUESTED_AT", nullable = false)
    private OffsetDateTime requestedAt;

    @Nullable
    @Column(name = "MODEL", length = 255)
    private String model;

    @NotNull
    @Column(name = "ENDPOINT", nullable = false, length = 50)
    private String endpoint;

    @NotNull
    @Column(name = "PROMPT_TOKENS", nullable = false)
    private Long promptTokens = 0L;

    @NotNull
    @Column(name = "COMPLETION_TOKENS", nullable = false)
    private Long completionTokens = 0L;

    @NotNull
    @Column(name = "USAGE_REPORTED", nullable = false)
    private Boolean usageReported = false;

    @NotNull
    @Column(name = "STATUS_CODE", nullable = false)
    private Integer statusCode;

    @NotNull
    @Column(name = "DURATION_MS", nullable = false)
    private Long durationMs = 0L;

    @NotNull
    @Column(name = "STREAMED", nullable = false)
    private Boolean streamed = false;

    @NotNull
    @Column(name = "CLIENT_CANCELLED", nullable = false)
    private Boolean clientCancelled = false;

    /**
     * Whether the proxy lowered (or set) the request's output token limit to the configured cap.
     */
    @NotNull
    @Column(name = "MAX_TOKENS_CLAMPED", nullable = false)
    private Boolean maxTokensClamped = false;

    /**
     * Whether the proxy cut a streamed answer off because it was repeating itself.
     */
    @NotNull
    @Column(name = "LOOP_ABORTED", nullable = false)
    private Boolean loopAborted = false;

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

    public ApiToken getToken() {
        return token;
    }

    public void setToken(ApiToken token) {
        this.token = token;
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

    public OffsetDateTime getRequestedAt() {
        return requestedAt;
    }

    public void setRequestedAt(OffsetDateTime requestedAt) {
        this.requestedAt = requestedAt;
    }

    @Nullable
    public String getEndUser() {
        return endUser;
    }

    public void setEndUser(@Nullable String endUser) {
        this.endUser = endUser;
    }

    public String getModel() {
        return model;
    }

    public void setModel(@Nullable String model) {
        this.model = model;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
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

    public Boolean getUsageReported() {
        return usageReported;
    }

    public void setUsageReported(Boolean usageReported) {
        this.usageReported = usageReported;
    }

    public Integer getStatusCode() {
        return statusCode;
    }

    public void setStatusCode(Integer statusCode) {
        this.statusCode = statusCode;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }

    public Boolean getStreamed() {
        return streamed;
    }

    public void setStreamed(Boolean streamed) {
        this.streamed = streamed;
    }

    public Boolean getClientCancelled() {
        return clientCancelled;
    }

    public void setClientCancelled(Boolean clientCancelled) {
        this.clientCancelled = clientCancelled;
    }

    public Boolean getMaxTokensClamped() {
        return maxTokensClamped;
    }

    public void setMaxTokensClamped(Boolean maxTokensClamped) {
        this.maxTokensClamped = maxTokensClamped;
    }

    public Boolean getLoopAborted() {
        return loopAborted;
    }

    public void setLoopAborted(Boolean loopAborted) {
        this.loopAborted = loopAborted;
    }

    @Nullable
    public UpstreamProvider getUpstream() {
        return upstream;
    }

    public void setUpstream(@Nullable UpstreamProvider upstream) {
        this.upstream = upstream;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public void setCost(BigDecimal cost) {
        this.cost = cost;
    }

    public Integer getContentFilterHits() {
        return contentFilterHits;
    }

    public void setContentFilterHits(Integer contentFilterHits) {
        this.contentFilterHits = contentFilterHits;
    }
}
