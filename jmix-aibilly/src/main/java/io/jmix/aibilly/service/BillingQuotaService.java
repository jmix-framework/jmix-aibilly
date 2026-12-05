package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.core.DataManager;
import io.jmix.core.entity.KeyValueEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

/**
 * The monthly token quota: which quota applies to a subject — a user (their
 * {@link ApiQuotaOverride}, else the default user quota) or a billing application (its own quota,
 * else the default application quota) — and how much of it the current UTC calendar month has
 * used. All reads are unconstrained: they filter on the owner {@code username}, which no
 * non-admin role may name in a value query, and the proxy's caller is not a
 * Jmix user at all.
 */
@Component("aibilly_BillingQuotaService")
public class BillingQuotaService {

    private final DataManager dataManager;
    private final BillingSettingsProvider settingsProvider;
    private final Clock clock;

    public BillingQuotaService(DataManager dataManager, BillingSettingsProvider settingsProvider) {
        this.dataManager = dataManager;
        this.settingsProvider = settingsProvider;
        this.clock = Clock.systemUTC();
    }

    /**
     * The token's subject's standing in the current month — a user's or an application's.
     *
     * @param identity the authenticated token
     * @return used tokens against the effective quota
     */
    public QuotaStatus currentStatus(ApiTokenIdentity identity) {
        BillingPeriod period = BillingPeriod.current(clock);
        UUID applicationId = identity.applicationId();
        if (applicationId != null) {
            return new QuotaStatus(usedApplicationTokens(applicationId, period), effectiveApplicationQuota(applicationId));
        }
        return status(String.valueOf(identity.username()), period);
    }

    /**
     * @param applicationId a billing application
     * @return its own quota if set, else the default application quota; {@code 0} = unlimited
     */
    public long effectiveApplicationQuota(UUID applicationId) {
        Long own = dataManager.unconstrained().load(BillingApplication.class).id(applicationId).optional()
                .map(BillingApplication::getMonthlyTokenQuota).orElse(null);
        return own != null ? Math.max(0L, own) : settingsProvider.current().defaultApplicationMonthlyTokenQuota();
    }

    /**
     * @param applicationId a billing application
     * @param period        the month
     * @return prompt + completion tokens metered for the application in the period
     */
    public long usedApplicationTokens(UUID applicationId, BillingPeriod period) {
        KeyValueEntity row = dataManager.unconstrained().loadValues(
                        "select sum(u.promptTokens), sum(u.completionTokens) from aibilly_ApiUsageRecord u"
                                + " where u.application.id = :app and u.requestedAt >= :from and u.requestedAt < :to")
                .properties("prompt", "completion")
                .parameter("app", applicationId)
                .parameter("from", period.from())
                .parameter("to", period.to())
                .one();
        return asLong(row.getValue("prompt")) + asLong(row.getValue("completion"));
    }

    /**
     * The user's standing in a given month, measured against the quota in force now.
     *
     * @param username the owner
     * @param period   the month
     * @return used tokens against the effective quota
     */
    public QuotaStatus status(String username, BillingPeriod period) {
        return new QuotaStatus(usedTokens(username, period), effectiveQuota(username));
    }

    /**
     * @param username the owner
     * @return the override for the user if any, else the default; {@code 0} = unlimited
     */
    public long effectiveQuota(String username) {
        return findOverride(username)
                .map(o -> Math.max(0L, o.getMonthlyTokenQuota()))
                .orElseGet(() -> settingsProvider.current().defaultMonthlyTokenQuota());
    }

    /**
     * @param username the owner
     * @return the user's quota override, if an administrator set one
     */
    public Optional<ApiQuotaOverride> findOverride(String username) {
        return dataManager.unconstrained().load(ApiQuotaOverride.class)
                .query("select q from aibilly_ApiQuotaOverride q where q.username = :username")
                .parameter("username", username)
                .optional();
    }

    /**
     * @param username the owner
     * @param period   the month
     * @return prompt + completion tokens metered for the user in the period
     */
    public long usedTokens(String username, BillingPeriod period) {
        KeyValueEntity row = dataManager.unconstrained().loadValues(
                        "select sum(u.promptTokens), sum(u.completionTokens) from aibilly_ApiUsageRecord u"
                                + " where u.username = :username and u.requestedAt >= :from and u.requestedAt < :to")
                .properties("prompt", "completion")
                .parameter("username", username)
                .parameter("from", period.from())
                .parameter("to", period.to())
                .one();
        return asLong(row.getValue("prompt")) + asLong(row.getValue("completion"));
    }

    static long asLong(@Nullable Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
