package io.jmix.aibilly.proxy;

import io.jmix.aibilly.service.gateway.UpstreamTarget;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import reactor.netty.http.client.HttpClientRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

/**
 * The upstream half of the proxy: one non-blocking HTTP exchange with the model server over
 * Spring {@link WebClient} (reactor-netty), exposed as a {@link Flux} of {@link ProxySignal}s —
 * the status/headers first, then the body chunks exactly as they arrive (nothing is buffered or
 * aggregated, so an SSE stream stays a stream).
 * <p>
 * Request headers are forwarded except hop-by-hop ones, the client's credentials
 * ({@code Authorization}, {@code x-api-key}), cookies, forwarding headers and
 * {@code Accept-Encoding} (the body must arrive uncompressed so usage can be read from it). The
 * provider's secret is presented per its auth scheme: {@code Authorization: Bearer} (also as
 * {@code x-api-key} on the Anthropic-style endpoint), {@code x-api-key}, or a custom header.
 */
public class BillingUpstreamClient {

    private static final Set<String> SKIPPED_REQUEST_HEADERS = Set.of(
            "host", "authorization", "x-api-key", "content-length", "connection", "keep-alive",
            "transfer-encoding", "te", "trailer", "upgrade", "expect", "cookie", "accept-encoding",
            "proxy-authorization", "proxy-connection", "forwarded", "x-forwarded-for", "x-forwarded-host",
            "x-forwarded-proto", "x-forwarded-port", "x-forwarded-prefix", "x-real-ip");

    private final WebClient webClient;

    /**
     * @param webClient the configured client (connect timeout, connection pool, default idle timeout)
     */
    public BillingUpstreamClient(WebClient webClient) {
        this.webClient = webClient;
    }

    /**
     * Starts the exchange lazily (on subscription).
     *
     * @param upstream      the provider (base URL, auth, timeout)
     * @param endpoint      the endpoint being proxied
     * @param queryString   the raw query string, or {@code null}
     * @param clientHeaders the client's request headers
     * @param body          the (possibly rewritten) body; empty for none
     * @param idleTimeout   upstream idle timeout for this request, or {@code null} for the client's default
     * @return head first, then body chunks
     */
    public Flux<ProxySignal> exchange(UpstreamTarget upstream, ProxyEndpoint endpoint, @Nullable String queryString,
                                      HttpHeaders clientHeaders, byte[] body, @Nullable Duration idleTimeout) {
        URI uri = URI.create(upstream.baseUrl() + endpoint.path()
                + (StringUtils.hasText(queryString) ? "?" + queryString : ""));
        WebClient.RequestBodySpec spec = webClient.method(HttpMethod.valueOf(endpoint.method()))
                .uri(uri)
                .httpRequest(httpRequest -> {
                    if (idleTimeout != null && httpRequest.getNativeRequest() instanceof HttpClientRequest nettyRequest) {
                        nettyRequest.responseTimeout(idleTimeout);
                    }
                })
                .headers(headers -> {
                    clientHeaders.forEach((name, values) -> {
                        if (!SKIPPED_REQUEST_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                            headers.put(name, values);
                        }
                    });
                    authenticate(headers, upstream, endpoint);
                });
        WebClient.RequestHeadersSpec<?> request = body.length > 0 ? spec.bodyValue(body) : spec;
        return request.exchangeToFlux(response -> Flux.concat(
                Mono.just(new ProxySignal.Head(response.statusCode().value(), response.headers().asHttpHeaders())),
                response.bodyToFlux(DataBuffer.class).map(ProxySignal.Chunk::new)));
    }

    /**
     * Fetches the provider's own model list ({@code GET /v1/models}) as JSON bytes.
     *
     * @param upstream the provider
     * @param timeout  how long to wait
     * @return the body, or empty on any failure
     */
    public Mono<byte[]> models(UpstreamTarget upstream, Duration timeout) {
        return webClient.get().uri(URI.create(upstream.baseUrl() + ProxyEndpoint.MODELS.path()))
                .headers(headers -> authenticate(headers, upstream, ProxyEndpoint.MODELS))
                .retrieve().bodyToMono(byte[].class)
                .timeout(timeout)
                .onErrorResume(e -> Mono.empty());
    }

    private static void authenticate(HttpHeaders headers, UpstreamTarget upstream, ProxyEndpoint endpoint) {
        String secret = upstream.secret();
        if (secret == null) {
            return;
        }
        switch (upstream.authScheme()) {
            case BEARER -> {
                headers.setBearerAuth(secret);
                if (endpoint.style() == ProxyEndpoint.ApiStyle.ANTHROPIC) {
                    headers.set("x-api-key", secret);
                }
            }
            case X_API_KEY -> headers.set("x-api-key", secret);
            case CUSTOM_HEADER -> headers.set(StringUtils.hasText(upstream.authHeaderName())
                    ? upstream.authHeaderName() : "Authorization", secret);
        }
    }
}
