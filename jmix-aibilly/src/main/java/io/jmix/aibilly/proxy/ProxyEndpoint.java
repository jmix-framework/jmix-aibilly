package io.jmix.aibilly.proxy;

import org.jspecify.annotations.Nullable;

/**
 * The exact upstream paths the proxy forwards. Anything else under {@code /v1} is answered 404
 * without contacting the upstream.
 */
public enum ProxyEndpoint {

    CHAT_COMPLETIONS("/v1/chat/completions", "POST", ApiStyle.OPENAI, true),
    COMPLETIONS("/v1/completions", "POST", ApiStyle.OPENAI, true),
    MESSAGES("/v1/messages", "POST", ApiStyle.ANTHROPIC, true),
    MODELS("/v1/models", "GET", ApiStyle.OPENAI, false);

    /**
     * Root every upstream serves the endpoints under; {@link #path()} is relative to the upstream
     * origin and always starts with it, whatever {@code jmix.aibilly.proxy.path} is.
     */
    public static final String UPSTREAM_ROOT = "/v1";

    /**
     * Wire dialect of an endpoint: decides how usage is read and how errors are worded.
     */
    public enum ApiStyle {
        OPENAI,
        ANTHROPIC
    }

    private final String path;
    private final String method;
    private final ApiStyle style;
    private final boolean metered;

    ProxyEndpoint(String path, String method, ApiStyle style, boolean metered) {
        this.path = path;
        this.method = method;
        this.style = style;
        this.metered = metered;
    }

    /**
     * @return the upstream-relative path, e.g. {@code /v1/chat/completions}
     */
    public String path() {
        return path;
    }

    /**
     * @return the only HTTP method the endpoint accepts
     */
    public String method() {
        return method;
    }

    /**
     * @return the wire dialect
     */
    public ApiStyle style() {
        return style;
    }

    /**
     * @return whether a request is quota-checked and recorded as a usage row
     */
    public boolean metered() {
        return metered;
    }

    /**
     * @param path the app-relative request path (a trailing slash is tolerated)
     * @return the endpoint, or {@code null} for a path the proxy does not serve
     */
    public static @Nullable ProxyEndpoint fromPath(@Nullable String path) {
        if (path == null) {
            return null;
        }
        String normalized = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        for (ProxyEndpoint endpoint : values()) {
            if (endpoint.path.equals(normalized)) {
                return endpoint;
            }
        }
        return null;
    }

    /**
     * Resolves a request path under the configured proxy root, e.g. {@code /llm/chat/completions}
     * with root {@code /llm} → {@link #CHAT_COMPLETIONS}.
     *
     * @param path      the app-relative request path
     * @param proxyRoot the normalized proxy root ({@code jmix.aibilly.proxy.path})
     * @return the endpoint, or {@code null} for a path the proxy does not serve
     */
    public static @Nullable ProxyEndpoint fromProxyPath(@Nullable String path, String proxyRoot) {
        if (path == null || !(path.equals(proxyRoot) || path.startsWith(proxyRoot + "/"))) {
            return null;
        }
        return fromPath(UPSTREAM_ROOT + path.substring(proxyRoot.length()));
    }

    /**
     * Resolves the part of a request path below the proxy root (the servlet's path info).
     *
     * @param subPath e.g. {@code /chat/completions}
     * @return the endpoint, or {@code null} for a path the proxy does not serve
     */
    public static @Nullable ProxyEndpoint fromSubPath(@Nullable String subPath) {
        return subPath == null || subPath.isEmpty() ? null : fromPath(UPSTREAM_ROOT + subPath);
    }
}
