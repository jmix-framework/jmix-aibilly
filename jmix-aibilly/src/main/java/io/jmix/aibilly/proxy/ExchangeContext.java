package io.jmix.aibilly.proxy;

import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.BillingPricing;
import io.jmix.aibilly.service.BillingUsageRecorder;
import io.jmix.aibilly.service.ProxyLimits;
import io.jmix.aibilly.service.gateway.ContentFilter;
import io.jmix.aibilly.service.gateway.GatewayMetrics;
import io.jmix.aibilly.service.gateway.RouteTarget;
import io.jmix.aibilly.service.gateway.UpstreamBudgetTracker;
import io.jmix.aibilly.service.gateway.UpstreamTarget;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;

/**
 * Everything one {@link ProxyExchange} needs: what was requested and where it goes, under which
 * limits and prices, with which collaborators.
 *
 * @param endpoint       the proxied endpoint
 * @param identity       the billing subject
 * @param request        the prepared request
 * @param limits         effective limits (route overrides applied)
 * @param upstream       the provider
 * @param route          the route
 * @param responseFilter response redaction (empty = off)
 * @param pricing        price snapshot for the recorded cost
 * @param labels         metric labels
 * @param requestedAt    arrival time
 * @param startNanos     arrival {@link System#nanoTime()}
 * @param permit         the concurrency slot to release, if any
 * @param recorder       usage ledger writer
 * @param metrics        meters
 * @param budgetTracker  provider budgets
 */
record ExchangeContext(ProxyEndpoint endpoint, ApiTokenIdentity identity, ProxyRequestBody.Prepared request,
                       ProxyLimits limits, UpstreamTarget upstream, RouteTarget route, ContentFilter responseFilter,
                       BillingPricing pricing, GatewayMetrics.Labels labels, OffsetDateTime requestedAt,
                       long startNanos, ProxyConcurrencyLimiter.@Nullable Permit permit,
                       BillingUsageRecorder recorder, GatewayMetrics metrics, UpstreamBudgetTracker budgetTracker) {
}
