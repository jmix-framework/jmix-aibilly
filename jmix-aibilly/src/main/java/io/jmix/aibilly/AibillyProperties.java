package io.jmix.aibilly;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * Deployment configuration of the jmix-aibilly LLM gateway ({@code jmix.aibilly.*}). Everything
 * that may change at runtime (prices, quotas, output cap, loop guard, concurrency) lives in the
 * {@code BillingSettings} application settings instead and is edited in the UI.
 */
@ConfigurationProperties(prefix = "jmix.aibilly")
public class AibillyProperties {

    /**
     * Master switch. {@code false} (the default) answers every request under {@link Proxy#path}
     * with 404 before any token is looked at; the cabinet views show a "disabled" notice.
     */
    private final boolean enabled;

    /**
     * The {@code jmix.aibilly.proxy} group: where the proxy listens and what it accepts.
     */
    private final Proxy proxy;

    /**
     * The {@code jmix.aibilly.upstream} group: the bootstrap ("config-managed") upstream and the
     * HTTP client timeouts used for every upstream.
     */
    private final Upstream upstream;

    /**
     * Key encrypting upstream provider secrets at rest (AES-256-GCM; any string, hashed to a
     * 256-bit key with SHA-256). Required to store a secret on a provider; changing it makes the
     * stored secrets unreadable (re-enter them).
     */
    @Nullable
    private final String secretKey;

    /**
     * Optional webhook (HTTP POST, JSON) notified when a provider's monthly budget reaches 80 % and
     * 100 %. Blank = log only.
     */
    private final String alertWebhookUrl;

    /**
     * Code of the resource role that marks a user as entitled to personal API tokens when it is
     * among the user's authorities at sign-in (typically assigned by an identity provider). Its
     * presence records an {@code IDP} grant, its absence removes it.
     */
    private final String personalTokenRole;

    public AibillyProperties(@DefaultValue("false") boolean enabled,
                             @DefaultValue Proxy proxy,
                             @DefaultValue Upstream upstream,
                             @Nullable String secretKey,
                             @DefaultValue("") String alertWebhookUrl,
                             @DefaultValue("personal-api-tokens") String personalTokenRole) {
        this.enabled = enabled;
        this.proxy = proxy;
        this.upstream = upstream;
        this.secretKey = secretKey;
        this.alertWebhookUrl = alertWebhookUrl;
        this.personalTokenRole = personalTokenRole;
    }

    /**
     * @see #enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @see #proxy
     */
    public Proxy getProxy() {
        return proxy;
    }

    /**
     * @see #upstream
     */
    public Upstream getUpstream() {
        return upstream;
    }

    /**
     * @see #secretKey
     */
    @Nullable
    public String getSecretKey() {
        return secretKey;
    }

    /**
     * @see #alertWebhookUrl
     */
    public String getAlertWebhookUrl() {
        return alertWebhookUrl;
    }

    /**
     * @see #personalTokenRole
     */
    public String getPersonalTokenRole() {
        return personalTokenRole;
    }

    // Shortcuts used throughout the gateway code.

    /**
     * @return the normalized proxy root, e.g. {@code /v1}
     */
    public String getProxyPath() {
        return proxy.getPath();
    }

    public DataSize getMaxRequestSize() {
        return proxy.getMaxRequestSize();
    }

    public String getPublicBaseUrl() {
        return proxy.getPublicBaseUrl();
    }

    public String getUpstreamBaseUrl() {
        return upstream.getBaseUrl();
    }

    @Nullable
    public String getUpstreamApiKey() {
        return upstream.getApiKey();
    }

    public Duration getRequestTimeout() {
        return upstream.getRequestTimeout();
    }

    public Duration getConnectTimeout() {
        return upstream.getConnectTimeout();
    }

    /**
     * The {@code jmix.aibilly.proxy} group.
     */
    public static class Proxy {

        /**
         * App-relative root the OpenAI/Anthropic-compatible endpoints are served under
         * ({@code <path>/chat/completions}, {@code <path>/completions}, {@code <path>/messages},
         * {@code <path>/models}). Must not overlap the host application's own paths.
         */
        private final String path;

        /**
         * Largest request body accepted; a bigger one is answered 413 without contacting the
         * upstream.
         */
        private final DataSize maxRequestSize;

        /**
         * Public origin of the application as API clients see it, e.g.
         * {@code https://ai.example.com}; the cabinet shows {@code <origin><path>} as the base URL.
         * Blank derives the origin from the browser request.
         */
        private final String publicBaseUrl;

        /**
         * Request header an application token's caller names its end user in, for per-end-user
         * usage reports. Without the header the OpenAI body field {@code user} (Anthropic:
         * {@code metadata.user_id}) is used. Ignored for personal tokens; never forwarded upstream.
         * Blank disables the header (the body fields still apply).
         */
        private final String endUserHeader;

        public Proxy(@DefaultValue("/v1") String path,
                     @DefaultValue("32MB") DataSize maxRequestSize,
                     @DefaultValue("") String publicBaseUrl,
                     @DefaultValue(DEFAULT_END_USER_HEADER) String endUserHeader) {
            this.path = normalize(path);
            this.maxRequestSize = maxRequestSize;
            this.publicBaseUrl = publicBaseUrl;
            this.endUserHeader = endUserHeader == null ? "" : endUserHeader.strip();
        }

        /**
         * Default of {@code jmix.aibilly.proxy.end-user-header}.
         */
        public static final String DEFAULT_END_USER_HEADER = "X-Aibilly-End-User";

        /**
         * @see #endUserHeader
         */
        public String getEndUserHeader() {
            return endUserHeader;
        }

        private static String normalize(String path) {
            String p = path == null ? "" : path.trim();
            if (p.isEmpty() || "/".equals(p)) {
                throw new IllegalArgumentException("jmix.aibilly.proxy.path must be a non-root path such as /v1");
            }
            if (!p.startsWith("/")) {
                p = "/" + p;
            }
            while (p.endsWith("/")) {
                p = p.substring(0, p.length() - 1);
            }
            return p;
        }

        /**
         * @see #path
         */
        public String getPath() {
            return path;
        }

        /**
         * @see #maxRequestSize
         */
        public DataSize getMaxRequestSize() {
            return maxRequestSize;
        }

        /**
         * @see #publicBaseUrl
         */
        public String getPublicBaseUrl() {
            return publicBaseUrl;
        }
    }

    /**
     * The {@code jmix.aibilly.upstream} group.
     */
    public static class Upstream {

        /**
         * Origin of the bootstrap upstream, without the {@code /v1} suffix, e.g.
         * {@code https://api.openai.com} or {@code http://localhost:8000}. When set and the gateway
         * is enabled, the first start with no provider creates the config-managed provider
         * {@code local} and the catch-all route {@code *} to it; the provider's URL and key are then
         * always read from these properties. Blank = no bootstrap; configure providers in the UI.
         */
        private final String baseUrl;

        /**
         * Key presented to the bootstrap upstream as {@code Authorization: Bearer <key>} (and
         * {@code x-api-key} on {@code /v1/messages}), replacing the caller's token. Blank sends
         * no credentials.
         */
        @Nullable
        private final String apiKey;

        /**
         * Idle timeout towards any upstream: the longest silence tolerated before the response
         * headers or between two body reads. It does not cap a stream that keeps producing.
         * Overridable per provider and in the runtime settings.
         */
        private final Duration requestTimeout;

        /**
         * TCP connect timeout towards any upstream.
         */
        private final Duration connectTimeout;

        public Upstream(@DefaultValue("") String baseUrl,
                        @Nullable String apiKey,
                        @DefaultValue("15m") Duration requestTimeout,
                        @DefaultValue("10s") Duration connectTimeout) {
            this.baseUrl = baseUrl;
            this.apiKey = apiKey;
            this.requestTimeout = requestTimeout;
            this.connectTimeout = connectTimeout;
        }

        /**
         * @see #baseUrl
         */
        public String getBaseUrl() {
            return baseUrl;
        }

        /**
         * @see #apiKey
         */
        @Nullable
        public String getApiKey() {
            return apiKey;
        }

        /**
         * @see #requestTimeout
         */
        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        /**
         * @see #connectTimeout
         */
        public Duration getConnectTimeout() {
            return connectTimeout;
        }
    }
}
