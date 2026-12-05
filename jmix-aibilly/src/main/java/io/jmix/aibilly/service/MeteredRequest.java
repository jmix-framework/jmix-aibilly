package io.jmix.aibilly.service;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Everything the proxy knows about one finished request — the input of
 * {@link BillingUsageRecorder#record(MeteredRequest)}. No message content.
 *
 * @param tokenId          the token the request was authenticated with
 * @param username         the token's owning user, or {@code null} for an application
 * @param applicationId    the token's owning application, or {@code null} for a user
 * @param requestedAt      when the request arrived
 * @param endpoint         the proxied path, e.g. {@code /v1/chat/completions}
 * @param model            the model the client requested, else the one the response named
 * @param promptTokens     prompt (input) tokens
 * @param completionTokens completion (output) tokens
 * @param usageReported    whether the upstream reported the counts (else estimated / unknown)
 * @param statusCode       the HTTP status returned to the client
 * @param durationMs       wall time from arrival to the end of the response
 * @param streamed         whether the client asked for a stream
 * @param clientCancelled  whether the client went away before the response ended
 * @param maxTokensClamped whether the output token limit was lowered/set to the cap
 * @param loopAborted      whether the proxy cut a looping streamed answer off
 * @param upstreamId       the provider the request was routed to, or {@code null} if refused before routing
 * @param cost             the cost recorded for it
 * @param filterHits       content-filter redactions in the request (count only)
 * @param endUser          the end user an application named for the request, or {@code null}
 *                         (always {@code null} for a personal token)
 */
public record MeteredRequest(UUID tokenId, @Nullable String username, @Nullable UUID applicationId,
                             OffsetDateTime requestedAt, String endpoint,
                             @Nullable String model, long promptTokens, long completionTokens,
                             boolean usageReported, int statusCode, long durationMs, boolean streamed,
                             boolean clientCancelled, boolean maxTokensClamped, boolean loopAborted,
                             @Nullable UUID upstreamId, BigDecimal cost, int filterHits,
                             @Nullable String endUser) {
}
