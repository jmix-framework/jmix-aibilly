package io.jmix.aibilly.service.gateway;

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * A resolved model route.
 *
 * @param id                    route id
 * @param exposedModel          the model id clients use ({@code *} = catch-all)
 * @param upstreamModel         the name sent upstream, or {@code null} to keep the requested one
 * @param maxOutputTokens       route output cap, or {@code null} for the central one
 * @param maxConcurrentRequests route concurrency limit, or {@code null}/0 for none
 * @param loopGuardEnabled      route loop-guard switch, or {@code null} for the central one
 */
public record RouteTarget(UUID id, String exposedModel, @Nullable String upstreamModel,
                          @Nullable Long maxOutputTokens, @Nullable Integer maxConcurrentRequests,
                          @Nullable Boolean loopGuardEnabled) {

    /**
     * The exposed id of the catch-all route.
     */
    public static final String CATCH_ALL = "*";

    /**
     * @return whether this is the catch-all route
     */
    public boolean catchAll() {
        return CATCH_ALL.equals(exposedModel);
    }
}
