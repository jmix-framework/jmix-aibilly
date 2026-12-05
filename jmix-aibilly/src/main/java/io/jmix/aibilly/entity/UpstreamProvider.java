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
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * An upstream model server the LLM gateway forwards to: the local model server or an external
 * OpenAI/Anthropic-compatible provider. Requests reach it only through a {@link ModelRoute}.
 * <p>
 * The secret is stored only encrypted ({@code secretCiphertext}, AES-GCM with the deployment key)
 * and is never shown again after saving. A {@code configManaged} provider (the local one created
 * on first start) takes its base URL and secret from the deployment properties instead.
 * An {@code external} provider leaves the perimeter: access needs an explicit grant
 * ({@link UpstreamAccess}) and the content filters always apply.
 */
@JmixEntity
@Entity(name = "aibilly_UpstreamProvider")
@Table(name = "AIBILLY_UPSTREAM_PROVIDER", indexes = {
        @Index(name = "IDX_AIBILLY_UPSTREAM_PROVIDER_CODE", columnList = "CODE", unique = true)
})
public class UpstreamProvider {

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

    @NotNull
    @Column(name = "CODE", nullable = false, length = 50)
    private String code;

    /**
     * Origin without {@code /v1}, e.g. {@code https://api.example.com}; ignored when config-managed.
     */
    @Nullable
    @Column(name = "BASE_URL", length = 500)
    private String baseUrl;

    @NotNull
    @Column(name = "API_STYLE", nullable = false, length = 50)
    private String apiStyle = "BOTH";

    @NotNull
    @Column(name = "AUTH_SCHEME", nullable = false, length = 50)
    private String authScheme = "BEARER";

    /**
     * Header carrying the secret when the scheme is {@code CUSTOM_HEADER}.
     */
    @Nullable
    @Column(name = "AUTH_HEADER_NAME", length = 100)
    private String authHeaderName;

    /**
     * The secret, encrypted ({@code SecretCipher}); never decrypted for display.
     */
    @Nullable
    @Column(name = "SECRET_CIPHERTEXT", length = 2000)
    private String secretCiphertext;

    /**
     * Base URL and secret come from {@code jmix.aibilly.upstream.*} properties.
     */
    @NotNull
    @Column(name = "CONFIG_MANAGED", nullable = false)
    private Boolean configManaged = false;

    /**
     * Idle timeout towards this provider; {@code null} = the gateway default.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "TIMEOUT_SECONDS")
    private Integer timeoutSeconds;

    @NotNull
    @Column(name = "ACTIVE", nullable = false)
    private Boolean active = true;

    /**
     * Leaves the perimeter: explicit grants only, content filters mandatory.
     */
    @NotNull
    @Column(name = "IS_EXTERNAL", nullable = false)
    private Boolean external = false;

    /**
     * Request content filters for a local provider (always on for an external one).
     */
    @NotNull
    @Column(name = "CONTENT_FILTER_ENABLED", nullable = false)
    private Boolean contentFilterEnabled = false;

    /**
     * Redact responses of an external provider with the response-side rules.
     */
    @NotNull
    @Column(name = "RESPONSE_FILTER_ENABLED", nullable = false)
    private Boolean responseFilterEnabled = false;

    /**
     * Overrides the central prompt price; {@code null} = central.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "PROMPT_PRICE_PER_MILLION", precision = 19, scale = 6)
    private BigDecimal promptPricePerMillion;

    /**
     * Overrides the central completion price; {@code null} = central.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "COMPLETION_PRICE_PER_MILLION", precision = 19, scale = 6)
    private BigDecimal completionPricePerMillion;

    /**
     * Monthly cost budget for everyone together; when reached the provider answers 429. {@code null} = none.
     */
    @Nullable
    @PositiveOrZero
    @Column(name = "MONTHLY_BUDGET", precision = 19, scale = 6)
    private BigDecimal monthlyBudget;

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
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(@Nullable String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public UpstreamApiStyle getApiStyle() {
        return UpstreamApiStyle.fromId(apiStyle);
    }

    public void setApiStyle(UpstreamApiStyle apiStyle) {
        this.apiStyle = apiStyle == null ? null : apiStyle.getId();
    }

    public UpstreamAuthScheme getAuthScheme() {
        return UpstreamAuthScheme.fromId(authScheme);
    }

    public void setAuthScheme(UpstreamAuthScheme authScheme) {
        this.authScheme = authScheme == null ? null : authScheme.getId();
    }

    @Nullable
    public String getAuthHeaderName() {
        return authHeaderName;
    }

    public void setAuthHeaderName(@Nullable String authHeaderName) {
        this.authHeaderName = authHeaderName;
    }

    @Nullable
    public String getSecretCiphertext() {
        return secretCiphertext;
    }

    public void setSecretCiphertext(@Nullable String secretCiphertext) {
        this.secretCiphertext = secretCiphertext;
    }

    public Boolean getConfigManaged() {
        return configManaged;
    }

    public void setConfigManaged(Boolean configManaged) {
        this.configManaged = configManaged;
    }

    @Nullable
    public Integer getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(@Nullable Integer timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    public Boolean getExternal() {
        return external;
    }

    public void setExternal(Boolean external) {
        this.external = external;
    }

    public Boolean getContentFilterEnabled() {
        return contentFilterEnabled;
    }

    public void setContentFilterEnabled(Boolean contentFilterEnabled) {
        this.contentFilterEnabled = contentFilterEnabled;
    }

    public Boolean getResponseFilterEnabled() {
        return responseFilterEnabled;
    }

    public void setResponseFilterEnabled(Boolean responseFilterEnabled) {
        this.responseFilterEnabled = responseFilterEnabled;
    }

    @Nullable
    public BigDecimal getPromptPricePerMillion() {
        return promptPricePerMillion;
    }

    public void setPromptPricePerMillion(@Nullable BigDecimal promptPricePerMillion) {
        this.promptPricePerMillion = promptPricePerMillion;
    }

    @Nullable
    public BigDecimal getCompletionPricePerMillion() {
        return completionPricePerMillion;
    }

    public void setCompletionPricePerMillion(@Nullable BigDecimal completionPricePerMillion) {
        this.completionPricePerMillion = completionPricePerMillion;
    }

    @Nullable
    public BigDecimal getMonthlyBudget() {
        return monthlyBudget;
    }

    public void setMonthlyBudget(@Nullable BigDecimal monthlyBudget) {
        this.monthlyBudget = monthlyBudget;
    }

}
