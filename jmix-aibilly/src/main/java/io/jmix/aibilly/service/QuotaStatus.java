package io.jmix.aibilly.service;

/**
 * A user's standing against their monthly quota.
 *
 * @param usedTokens prompt + completion tokens used in the period so far
 * @param quota      the effective monthly quota; {@code 0} means unlimited
 */
public record QuotaStatus(long usedTokens, long quota) {

    /**
     * @return whether the quota is limited
     */
    public boolean limited() {
        return quota > 0;
    }

    /**
     * A request is refused once usage has reached the quota — the check runs before
     * forwarding, so the request that crosses the line still completes.
     *
     * @return whether new requests must be refused
     */
    public boolean exhausted() {
        return limited() && usedTokens >= quota;
    }

    /**
     * @return tokens left this period, never negative; {@link Long#MAX_VALUE} when unlimited
     */
    public long remaining() {
        return limited() ? Math.max(0L, quota - usedTokens) : Long.MAX_VALUE;
    }
}
