package io.jmix.aibilly.service;

/**
 * A snapshot of the proxy's runtime-editable protections against a stuck or looping model.
 *
 * @param maxOutputTokens         cap on output tokens per request; {@code 0} = no cap
 * @param loopGuardEnabled        whether streamed answers are checked for a repeating loop
 * @param loopGuardTailChars      N — length of the answer tail looked for earlier in the answer
 * @param loopGuardMinRepeats     K — earlier occurrences of the tail that make it a loop
 * @param maxConcurrentPerSubject in-flight requests per user (personal token); {@code 0} = unlimited
 * @param maxConcurrentPerApplication in-flight requests per application without a limit of its
 *                                own; {@code 0} = unlimited
 * @param maxConcurrentGlobal     in-flight requests across all subjects; {@code 0} = unlimited
 * @param upstreamTimeoutSeconds  upstream idle timeout; {@code 0} = the deployment default
 */
public record ProxyLimits(long maxOutputTokens, boolean loopGuardEnabled, int loopGuardTailChars,
                          int loopGuardMinRepeats, int maxConcurrentPerSubject, int maxConcurrentPerApplication,
                          int maxConcurrentGlobal,
                          int upstreamTimeoutSeconds) {

    /**
     * The defaults the settings entity declares — also the fallback when the settings cannot be read.
     */
    public static final ProxyLimits DEFAULTS = new ProxyLimits(16384L, true, 400, 3, 1, 4, 8, 0);

    /**
     * @param identity the caller
     * @return the concurrency limit that applies to it: an application's own limit, else the
     * application default; for a user the per-user default
     */
    public int concurrencyLimitFor(ApiTokenIdentity identity) {
        if (!identity.isApplication()) {
            return maxConcurrentPerSubject;
        }
        Integer own = identity.applicationConcurrentLimit();
        return own != null ? Math.max(0, own) : maxConcurrentPerApplication;
    }
}
