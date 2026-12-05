package io.jmix.aibilly.service;

import java.math.BigDecimal;

/**
 * A user's headline figures for one billing month — the cabinet's tiles.
 *
 * @param period           the month
 * @param requests         metered requests
 * @param promptTokens     prompt tokens
 * @param completionTokens completion tokens
 * @param quota            the effective monthly quota now ({@code 0} = unlimited)
 * @param cost             estimated cost at the current prices
 * @param currency         the prices' currency label
 */
public record BillingMonthSummary(BillingPeriod period, long requests, long promptTokens, long completionTokens,
                                  long quota, BigDecimal cost, String currency) {

    /**
     * @return prompt + completion tokens
     */
    public long totalTokens() {
        return promptTokens + completionTokens;
    }

    /**
     * @return whether a quota applies
     */
    public boolean limited() {
        return quota > 0;
    }

    /**
     * @return tokens left under the quota (never negative); meaningless when unlimited
     */
    public long remaining() {
        return Math.max(0L, quota - totalTokens());
    }
}
