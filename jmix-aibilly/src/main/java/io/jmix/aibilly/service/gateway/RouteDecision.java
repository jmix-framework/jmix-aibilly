package io.jmix.aibilly.service.gateway;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;

/**
 * The outcome of routing one request: where it goes and under which per-provider quota, or why
 * it goes nowhere.
 *
 * @param outcome           routed, or the refusal reason
 * @param route             the route, when one matched
 * @param upstream          the provider, when one matched
 * @param monthlyTokenQuota the subject's token quota on that provider ({@code 0} = none)
 * @param monthlyCostQuota  the subject's cost quota on that provider ({@code null} = none)
 */
public record RouteDecision(Outcome outcome, @Nullable RouteTarget route, @Nullable UpstreamTarget upstream,
                            long monthlyTokenQuota, @Nullable BigDecimal monthlyCostQuota) {

    /**
     * Why a request was or was not routed.
     */
    public enum Outcome {
        ROUTED,
        /** No active route (nor catch-all) for the requested model. */
        UNKNOWN_MODEL,
        /** A route exists, but the subject may not use it. */
        DENIED,
        /** The provider does not speak the endpoint's dialect. */
        UNSUPPORTED_ENDPOINT
    }

    static RouteDecision refused(Outcome outcome, @Nullable RouteTarget route, @Nullable UpstreamTarget upstream) {
        return new RouteDecision(outcome, route, upstream, 0L, null);
    }
}
