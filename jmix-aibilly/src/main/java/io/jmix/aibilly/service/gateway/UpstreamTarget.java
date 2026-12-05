package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.entity.UpstreamApiStyle;
import io.jmix.aibilly.entity.UpstreamAuthScheme;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A resolved, ready-to-call upstream provider: its effective base URL and decrypted secret
 * (config-managed providers take both from the deployment properties). Lives only for one
 * request; never shown in the UI.
 *
 * @param id                        provider id
 * @param code                      provider code (metrics tag, logs)
 * @param baseUrl                   origin without {@code /v1}
 * @param apiStyle                  dialects it speaks
 * @param authScheme                how the secret is presented
 * @param authHeaderName            custom header name, for {@code CUSTOM_HEADER}
 * @param secret                    the plain secret, or {@code null} for none
 * @param external                  leaves the perimeter
 * @param requestFilter             request content filters on (always for external)
 * @param responseFilter            response redaction on (external only)
 * @param timeoutSeconds            idle timeout, or {@code null} for the gateway default
 * @param promptPricePerMillion     provider prompt price, or {@code null} for the central one
 * @param completionPricePerMillion provider completion price, or {@code null}
 * @param monthlyBudget             monthly cost budget, or {@code null} for none
 */
public record UpstreamTarget(UUID id, String code, String baseUrl, UpstreamApiStyle apiStyle,
                             UpstreamAuthScheme authScheme, @Nullable String authHeaderName,
                             @Nullable String secret, boolean external, boolean requestFilter,
                             boolean responseFilter, @Nullable Integer timeoutSeconds,
                             @Nullable BigDecimal promptPricePerMillion,
                             @Nullable BigDecimal completionPricePerMillion,
                             @Nullable BigDecimal monthlyBudget) {

    /**
     * @param anthropic whether the endpoint is the Anthropic-style {@code /v1/messages}
     * @return whether this provider serves that dialect
     */
    public boolean supports(boolean anthropic) {
        return apiStyle == UpstreamApiStyle.BOTH
                || (anthropic ? apiStyle == UpstreamApiStyle.ANTHROPIC : apiStyle == UpstreamApiStyle.OPENAI);
    }

    @Override
    public String toString() {
        return "UpstreamTarget[" + code + " " + baseUrl + "]"; // never the secret
    }
}
