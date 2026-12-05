package io.jmix.aibilly.service.gateway;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * The gateway's Micrometer meters (scraped at {@code /actuator/prometheus}). Names are given in
 * Micrometer form; Prometheus renders them with {@code _total} / {@code _seconds} suffixes, e.g.
 * {@code aibilly.requests} → {@code aibilly_requests_total}.
 * <p>
 * Cardinality: tags are the provider code, the route's exposed model id (admin-defined; the
 * catch-all is {@code *}, never the client's free-form model name), the subject type, the
 * application code (bounded, admin-defined; {@code none} for users), status, streamed flag,
 * rule code and action. <b>Never a username.</b>
 */
@Component("aibilly_GatewayMetrics")
public class GatewayMetrics {

    /** Prefix of every meter name. */
    public static final String PREFIX = "aibilly.";

    private final MeterRegistry registry;
    private final Map<String, AtomicInteger> inFlight = new ConcurrentHashMap<>();
    private final Map<String, Boolean> budgetGauges = new ConcurrentHashMap<>();

    public GatewayMetrics(ObjectProvider<MeterRegistry> registry) {
        this.registry = registry.getIfAvailable(SimpleMeterRegistry::new);
    }

    /**
     * Tags shared by request-level meters.
     *
     * @param upstream    provider code
     * @param route       route exposed id
     * @param subjectType {@code user} / {@code application}
     * @param application application code or {@code none}
     */
    public record Labels(String upstream, String route, String subjectType, String application) {
    }

    /**
     * Counts a finished request with its tokens and cost.
     *
     * @param labels           request labels
     * @param status           HTTP status returned to the client
     * @param streamed         whether streamed
     * @param promptTokens     prompt tokens
     * @param completionTokens completion tokens
     * @param cost             recorded cost
     * @param duration         wall time
     */
    public void requestFinished(Labels labels, int status, boolean streamed, long promptTokens,
                                long completionTokens, double cost, Duration duration) {
        Counter.builder(PREFIX + "requests").description("Proxied requests")
                .tags("upstream", labels.upstream(), "route", labels.route(), "subject_type", labels.subjectType(),
                        "application", labels.application(), "status", String.valueOf(status),
                        "streamed", String.valueOf(streamed))
                .register(registry).increment();
        tokens(labels, "prompt", promptTokens);
        tokens(labels, "completion", completionTokens);
        Counter.builder(PREFIX + "cost").description("Recorded cost (billing currency)")
                .tags("upstream", labels.upstream(), "route", labels.route(), "subject_type", labels.subjectType(),
                        "application", labels.application())
                .register(registry).increment(cost);
        Timer.builder(PREFIX + "request.duration").description("Request wall time")
                .tags("upstream", labels.upstream(), "route", labels.route(), "streamed", String.valueOf(streamed))
                .publishPercentileHistogram()
                .maximumExpectedValue(Duration.ofMinutes(30))
                .register(registry).record(duration);
    }

    private void tokens(Labels labels, String kind, long amount) {
        if (amount <= 0) {
            return;
        }
        Counter.builder(PREFIX + "tokens").description("Metered tokens")
                .tags("upstream", labels.upstream(), "route", labels.route(), "subject_type", labels.subjectType(),
                        "application", labels.application(), "kind", kind)
                .register(registry).increment(amount);
    }

    /**
     * @param upstream provider code
     * @param route    route exposed id
     * @param ttft     time from request arrival to the first response body bytes
     */
    public void timeToFirstToken(String upstream, String route, Duration ttft) {
        Timer.builder(PREFIX + "time.to.first.token").description("Time to the first response body bytes")
                .tags("upstream", upstream, "route", route)
                .publishPercentileHistogram()
                .maximumExpectedValue(Duration.ofMinutes(15))
                .register(registry).record(ttft);
    }

    /**
     * @param upstream provider code
     * @return the in-flight counter of the provider (registered as a gauge on first use)
     */
    public AtomicInteger inFlight(String upstream) {
        return inFlight.computeIfAbsent(upstream, code -> {
            AtomicInteger value = new AtomicInteger();
            Gauge.builder(PREFIX + "inflight", value, AtomicInteger::get).description("In-flight requests")
                    .tag("upstream", code).register(registry);
            return value;
        });
    }

    /**
     * @param upstream    provider code ({@code none} before routing)
     * @param subjectType subject type
     * @param kind        {@code subject} (monthly quota), {@code upstream_tokens}, {@code upstream_cost},
     *                    {@code budget}
     */
    public void quotaRejected(String upstream, String subjectType, String kind) {
        Counter.builder(PREFIX + "quota.rejections").description("Requests refused by a quota or budget")
                .tags("upstream", upstream, "subject_type", subjectType, "kind", kind)
                .register(registry).increment();
    }

    /**
     * @param scope {@code subject}, {@code route} or {@code global}
     */
    public void concurrencyRejected(String scope) {
        Counter.builder(PREFIX + "concurrency.rejections").description("Requests refused by a concurrency limit")
                .tag("scope", scope).register(registry).increment();
    }

    /**
     * @param upstream provider code
     * @param route    route exposed id
     */
    public void loopAborted(String upstream, String route) {
        Counter.builder(PREFIX + "loop.aborts").description("Streamed answers cut off as loops")
                .tags("upstream", upstream, "route", route).register(registry).increment();
    }

    /**
     * @param upstream  provider code
     * @param rule      rule code
     * @param action    {@code block} / {@code redact}
     * @param direction {@code request} / {@code response}
     * @param hits      how many
     */
    public void contentFilterHit(String upstream, String rule, String action, String direction, int hits) {
        Counter.builder(PREFIX + "content.filter.hits").description("Content filter matches (never the content)")
                .tags("upstream", upstream, "rule", rule, "action", action, "direction", direction)
                .register(registry).increment(hits);
    }

    /**
     * @param upstream provider code
     * @param kind     {@code error}, {@code timeout} or {@code status_5xx}
     */
    public void upstreamError(String upstream, String kind) {
        Counter.builder(PREFIX + "upstream.errors").description("Upstream failures")
                .tags("upstream", upstream, "kind", kind).register(registry).increment();
    }

    /**
     * @param upstream provider code ({@code none} when no route matched)
     * @param reason   {@code denied}, {@code unknown_model}, {@code unsupported_endpoint}
     */
    public void routeRefused(String upstream, String reason) {
        Counter.builder(PREFIX + "route.refusals").description("Requests refused by routing or access")
                .tags("upstream", upstream, "reason", reason).register(registry).increment();
    }

    /**
     * Registers (once) the budget-utilisation gauge of a provider.
     *
     * @param upstream provider code
     * @param ratio    month cost / budget, {@code NaN} without a budget
     */
    public void budgetGauge(String upstream, Supplier<Number> ratio) {
        budgetGauges.computeIfAbsent(upstream, code -> {
            Gauge.builder(PREFIX + "budget.utilization", ratio).description("Month-to-date cost / monthly budget")
                    .tag("upstream", code).register(registry);
            return Boolean.TRUE;
        });
    }

    /**
     * @return the registry (tests)
     */
    public MeterRegistry registry() {
        return registry;
    }
}
