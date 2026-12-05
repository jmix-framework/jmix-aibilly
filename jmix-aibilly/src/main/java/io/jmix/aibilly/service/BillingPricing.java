package io.jmix.aibilly.service;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.UUID;

/**
 * A snapshot of the runtime-editable prices and default quotas, plus the cost arithmetic over
 * it. A usage row's cost uses the price override of its (requested) model when one exists, the
 * default prices otherwise.
 *
 * @param promptPricePerMillion               default price of one million prompt tokens
 * @param completionPricePerMillion           default price of one million completion tokens
 * @param currency                            currency label shown next to costs
 * @param defaultMonthlyTokenQuota            default monthly quota of a user; 0 = unlimited
 * @param defaultApplicationMonthlyTokenQuota default monthly quota of an application; 0 = unlimited
 * @param modelPrices                         per-model overrides, keyed by the requested model name
 * @param upstreamPrices                      per-provider prices, keyed by provider id (a missing
 *                                            half falls back to the default price)
 */
public record BillingPricing(BigDecimal promptPricePerMillion, BigDecimal completionPricePerMillion,
                             String currency, long defaultMonthlyTokenQuota,
                             long defaultApplicationMonthlyTokenQuota, Map<String, ModelPrice> modelPrices,
                             Map<UUID, ModelPrice> upstreamPrices) {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000L);
    private static final int COST_SCALE = 4;

    /**
     * A per-model price pair.
     *
     * @param promptPricePerMillion     price of one million prompt tokens
     * @param completionPricePerMillion price of one million completion tokens
     */
    public record ModelPrice(@Nullable BigDecimal promptPricePerMillion, @Nullable BigDecimal completionPricePerMillion) {
    }

    /**
     * Default prices only, no application quota, no model overrides.
     *
     * @param promptPricePerMillion     default prompt price
     * @param completionPricePerMillion default completion price
     * @param currency                  currency label
     * @param defaultMonthlyTokenQuota  default user quota
     */
    public BillingPricing(BigDecimal promptPricePerMillion, BigDecimal completionPricePerMillion, String currency,
                          long defaultMonthlyTokenQuota) {
        this(promptPricePerMillion, completionPricePerMillion, currency, defaultMonthlyTokenQuota, 0L, Map.of(), Map.of());
    }

    /**
     * Estimated cost of the given token counts at the default prices.
     *
     * @param promptTokens     prompt tokens
     * @param completionTokens completion tokens
     * @return the cost, rounded half-up to 4 decimals
     */
    public BigDecimal cost(long promptTokens, long completionTokens) {
        return cost(null, promptTokens, completionTokens);
    }

    /**
     * Estimated cost of the given token counts of one model.
     *
     * @param model            the model the tokens were spent on, if known
     * @param promptTokens     prompt tokens
     * @param completionTokens completion tokens
     * @return the cost, rounded half-up to 4 decimals
     */
    public BigDecimal cost(@Nullable String model, long promptTokens, long completionTokens) {
        return rawCost(model, promptTokens, completionTokens).setScale(COST_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * The unrounded cost — sum these and round once, so many small rows do not lose cents.
     *
     * @param model            the model, if known
     * @param promptTokens     prompt tokens
     * @param completionTokens completion tokens
     * @return the exact cost
     */
    public BigDecimal rawCost(@Nullable String model, long promptTokens, long completionTokens) {
        return rawCost(model, null, promptTokens, completionTokens);
    }

    /**
     * The unrounded cost with the full precedence: the requested model's price, else the
     * provider's price, else the default price.
     *
     * @param model            the requested model, if known
     * @param upstreamId       the provider, if known
     * @param promptTokens     prompt tokens
     * @param completionTokens completion tokens
     * @return the exact cost
     */
    public BigDecimal rawCost(@Nullable String model, @Nullable UUID upstreamId, long promptTokens,
                              long completionTokens) {
        ModelPrice price = model == null ? null : modelPrices.get(model);
        ModelPrice upstream = upstreamId == null ? null : upstreamPrices.get(upstreamId);
        BigDecimal promptPrice = price != null ? price.promptPricePerMillion()
                : upstream != null && upstream.promptPricePerMillion() != null ? upstream.promptPricePerMillion()
                : promptPricePerMillion;
        BigDecimal completionPrice = price != null ? price.completionPricePerMillion()
                : upstream != null && upstream.completionPricePerMillion() != null ? upstream.completionPricePerMillion()
                : completionPricePerMillion;
        return promptPrice.multiply(BigDecimal.valueOf(promptTokens))
                .add(completionPrice.multiply(BigDecimal.valueOf(completionTokens)))
                .divide(MILLION, 12, RoundingMode.HALF_UP);
    }

    /**
     * @param raw an unrounded cost sum
     * @return it rounded as costs are shown
     */
    public static BigDecimal round(BigDecimal raw) {
        return raw.setScale(COST_SCALE, RoundingMode.HALF_UP);
    }
}
