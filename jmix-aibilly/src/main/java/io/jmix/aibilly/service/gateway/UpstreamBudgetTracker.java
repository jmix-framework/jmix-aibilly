package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.core.DataManager;
import io.jmix.core.entity.KeyValueEntity;
import io.jmix.core.security.SystemAuthenticator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Month-to-date cost per provider against its monthly budget: a cached sum of the recorded
 * usage cost (refreshed from the database at most every 30 s, and bumped in memory on every
 * recorded request), the 429 decision when the budget is used up, the
 * {@code aibilly.budget.utilization} gauge, and the threshold alerts — an ERROR/WARN log and
 * an optional webhook POST when a provider crosses 80 % and 100 % in a month (once each per
 * month and instance).
 */
@Component("aibilly_UpstreamBudgetTracker")
public class UpstreamBudgetTracker {

    private static final Logger log = LoggerFactory.getLogger(UpstreamBudgetTracker.class);
    private static final Duration REFRESH = Duration.ofSeconds(30);
    private static final BigDecimal[] THRESHOLDS = {new BigDecimal("0.8"), BigDecimal.ONE};

    private final DataManager dataManager;
    private final SystemAuthenticator systemAuthenticator;
    private final GatewayMetrics metrics;
    private final @Nullable WebClient webhook;
    private final Clock clock = Clock.systemUTC();

    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final Set<String> alerted = ConcurrentHashMap.newKeySet();

    private static final class Entry {
        private volatile YearMonth month;
        private volatile BigDecimal cost;
        private volatile Instant loadedAt;
        private volatile @Nullable BigDecimal budget;

        private Entry(YearMonth month, BigDecimal cost, Instant loadedAt) {
            this.month = month;
            this.cost = cost;
            this.loadedAt = loadedAt;
        }
    }

    public UpstreamBudgetTracker(DataManager dataManager, SystemAuthenticator systemAuthenticator,
                                 GatewayMetrics metrics, AibillyProperties properties,
                                 ObjectProvider<WebClient.Builder> webClientBuilder) {
        this.dataManager = dataManager;
        this.systemAuthenticator = systemAuthenticator;
        this.metrics = metrics;
        String url = properties.getAlertWebhookUrl();
        this.webhook = StringUtils.hasText(url) ? webClientBuilder.getIfAvailable(WebClient::builder).clone().baseUrl(url).build() : null;
    }

    /**
     * @param upstream the provider
     * @return whether its monthly budget is used up (always {@code false} without a budget)
     */
    public boolean exhausted(UpstreamTarget upstream) {
        BigDecimal budget = upstream.monthlyBudget();
        register(upstream);
        return budget != null && budget.signum() > 0 && monthCost(upstream.id()).compareTo(budget) >= 0;
    }

    /**
     * @param upstreamId the provider
     * @return its recorded cost this UTC month
     */
    public BigDecimal monthCost(UUID upstreamId) {
        YearMonth month = YearMonth.now(clock);
        Entry entry = entries.get(upstreamId);
        if (entry == null || !entry.month.equals(month)
                || entry.loadedAt.plus(REFRESH).isBefore(Instant.now(clock))) {
            BigDecimal cost = load(upstreamId, BillingPeriod.of(month));
            if (entry == null) {
                entry = new Entry(month, cost, Instant.now(clock));
                entries.put(upstreamId, entry);
            } else {
                entry.month = month;
                entry.cost = cost;
                entry.loadedAt = Instant.now(clock);
            }
        }
        return entry.cost;
    }

    /**
     * Adds a just-recorded request's cost and fires the threshold alerts it crosses.
     *
     * @param upstream the provider
     * @param cost     the recorded cost
     */
    public void recorded(UpstreamTarget upstream, BigDecimal cost) {
        register(upstream);
        BigDecimal before = monthCost(upstream.id());
        Entry entry = entries.get(upstream.id());
        BigDecimal after = before.add(cost);
        if (entry != null) {
            entry.cost = after;
        }
        BigDecimal budget = upstream.monthlyBudget();
        if (budget == null || budget.signum() <= 0) {
            return;
        }
        for (BigDecimal threshold : THRESHOLDS) {
            BigDecimal limit = budget.multiply(threshold);
            if (after.compareTo(limit) >= 0 && alerted.add(upstream.id() + "/" + YearMonth.now(clock) + "/" + threshold)) {
                alert(upstream, threshold, after, budget);
            }
        }
    }

    private void register(UpstreamTarget upstream) {
        Entry entry = entries.get(upstream.id());
        if (entry != null) {
            entry.budget = upstream.monthlyBudget();
        }
        UUID id = upstream.id();
        metrics.budgetGauge(upstream.code(), () -> {
            Entry e = entries.get(id);
            if (e == null || e.budget == null || e.budget.signum() <= 0) {
                return Double.NaN;
            }
            return e.cost.divide(e.budget, 6, RoundingMode.HALF_UP).doubleValue();
        });
        if (entry == null) {
            monthCost(id);
            Entry created = entries.get(id);
            if (created != null) {
                created.budget = upstream.monthlyBudget();
            }
        }
    }

    private void alert(UpstreamTarget upstream, BigDecimal threshold, BigDecimal cost, BigDecimal budget) {
        int percent = threshold.multiply(BigDecimal.valueOf(100)).intValue();
        if (percent >= 100) {
            log.error("LLM gateway budget of upstream {} exhausted: {} of {} this month — it now answers 429",
                    upstream.code(), cost.toPlainString(), budget.toPlainString());
        } else {
            log.warn("LLM gateway budget of upstream {} at {}%: {} of {} this month",
                    upstream.code(), percent, cost.toPlainString(), budget.toPlainString());
        }
        if (webhook != null) {
            webhook.post().contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("event", "aibilly_budget_threshold", "upstream", upstream.code(),
                            "thresholdPercent", percent, "monthCost", cost.toPlainString(),
                            "monthlyBudget", budget.toPlainString(), "month", YearMonth.now(clock).toString()))
                    .retrieve().toBodilessEntity()
                    .timeout(Duration.ofSeconds(10))
                    .subscribe(ok -> { }, e -> log.warn("Budget alert webhook failed: {}", e.toString()));
        }
    }

    private BigDecimal load(UUID upstreamId, BillingPeriod period) {
        try {
            return systemAuthenticator.withSystem(() -> {
                KeyValueEntity row = dataManager.unconstrained().loadValues(
                                "select sum(u.cost) from aibilly_ApiUsageRecord u where u.upstream.id = :upstream"
                                        + " and u.requestedAt >= :from and u.requestedAt < :to")
                        .properties("cost")
                        .parameter("upstream", upstreamId)
                        .parameter("from", period.from())
                        .parameter("to", period.to())
                        .one();
                Object value = row.getValue("cost");
                return value instanceof BigDecimal d ? d : value instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO;
            });
        } catch (RuntimeException e) {
            log.warn("Could not read the month cost of upstream {}: {}", upstreamId, e.toString());
            Entry entry = entries.get(upstreamId);
            return entry != null ? entry.cost : BigDecimal.ZERO;
        }
    }
}
