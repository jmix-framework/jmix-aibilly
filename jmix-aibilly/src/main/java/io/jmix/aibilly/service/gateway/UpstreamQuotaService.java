package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.core.DataManager;
import io.jmix.core.entity.KeyValueEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;

/**
 * A subject's month-to-date usage on one provider — tokens and recorded cost — and the check
 * against the per-provider quotas of its {@link io.jmix.aibilly.entity.UpstreamAccess} grant.
 * Unconstrained and owner-scoped in code, like every billing query.
 */
@Component("aibilly_UpstreamQuotaService")
public class UpstreamQuotaService {

    private final DataManager dataManager;
    private final Clock clock = Clock.systemUTC();

    public UpstreamQuotaService(DataManager dataManager) {
        this.dataManager = dataManager;
    }

    /**
     * Which per-provider quota, if any, the subject has used up.
     *
     * @param identity the subject
     * @param decision the routing decision carrying the quotas
     * @return {@code upstream_tokens}, {@code upstream_cost}, or {@code null} when within both
     */
    public @Nullable String exhausted(ApiTokenIdentity identity, RouteDecision decision) {
        UpstreamTarget upstream = decision.upstream();
        if (upstream == null || decision.monthlyTokenQuota() <= 0 && decision.monthlyCostQuota() == null) {
            return null;
        }
        BillingPeriod period = BillingPeriod.current(clock);
        String subjectFilter = identity.isApplication() ? "u.application.id = :subject" : "u.username = :subject";
        KeyValueEntity row = dataManager.unconstrained().loadValues(
                        "select sum(u.promptTokens), sum(u.completionTokens), sum(u.cost) from aibilly_ApiUsageRecord u"
                                + " where " + subjectFilter + " and u.upstream.id = :upstream"
                                + " and u.requestedAt >= :from and u.requestedAt < :to")
                .properties("prompt", "completion", "cost")
                .parameter("subject", identity.isApplication() ? identity.applicationId() : identity.username())
                .parameter("upstream", upstream.id())
                .parameter("from", period.from())
                .parameter("to", period.to())
                .one();
        long tokens = asLong(row.getValue("prompt")) + asLong(row.getValue("completion"));
        if (decision.monthlyTokenQuota() > 0 && tokens >= decision.monthlyTokenQuota()) {
            return "upstream_tokens";
        }
        Object cost = row.getValue("cost");
        BigDecimal spent = cost instanceof BigDecimal d ? d : cost instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO;
        BigDecimal costQuota = decision.monthlyCostQuota();
        if (costQuota != null && spent.compareTo(costQuota) >= 0) {
            return "upstream_cost";
        }
        return null;
    }

    private static long asLong(@Nullable Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
