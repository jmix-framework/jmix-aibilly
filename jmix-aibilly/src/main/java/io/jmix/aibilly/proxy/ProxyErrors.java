package io.jmix.aibilly.proxy;

import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The proxy's own error responses (as opposed to upstream errors, which pass through verbatim).
 * One body shape serves both dialects:
 * <pre>{"type":"error","error":{"message":"…","type":"…","code":"…","param":null}}</pre>
 * An OpenAI client reads {@code error.message/type/code}; an Anthropic client reads the
 * top-level {@code type:"error"} and {@code error.type/message}. The {@code error.type} value
 * follows the caller's dialect (e.g. {@code invalid_request_error} vs
 * {@code authentication_error}).
 */
public final class ProxyErrors {

    private static final JsonMapper MAPPER = JsonMapper.shared();

    private ProxyErrors() {
    }

    /**
     * An error kind with its HTTP status and per-dialect wording.
     */
    public enum Kind {
        NOT_FOUND(HttpServletResponse.SC_NOT_FOUND, "invalid_request_error", "not_found_error", "not_found"),
        MODEL_NOT_FOUND(HttpServletResponse.SC_NOT_FOUND, "invalid_request_error", "not_found_error", "model_not_found"),
        ACCESS_DENIED(HttpServletResponse.SC_FORBIDDEN, "permission_error", "permission_error", "model_access_denied"),
        CONTENT_BLOCKED(HttpServletResponse.SC_BAD_REQUEST, "invalid_request_error", "invalid_request_error",
                "content_filter_blocked"),
        BUDGET_EXCEEDED(429, "insufficient_quota", "rate_limit_error", "budget_exceeded"),
        METHOD_NOT_ALLOWED(HttpServletResponse.SC_METHOD_NOT_ALLOWED, "invalid_request_error",
                "invalid_request_error", "method_not_allowed"),
        UNAUTHORIZED(HttpServletResponse.SC_UNAUTHORIZED, "invalid_request_error", "authentication_error",
                "invalid_api_key"),
        QUOTA_EXCEEDED(429, "insufficient_quota", "rate_limit_error", "insufficient_quota"),
        CONCURRENCY_LIMIT(429, "rate_limit_exceeded", "rate_limit_error", "concurrency_limit_exceeded"),
        PAYLOAD_TOO_LARGE(413, "invalid_request_error", "request_too_large", "request_too_large"),
        BAD_GATEWAY(HttpServletResponse.SC_BAD_GATEWAY, "server_error", "api_error", "upstream_unavailable"),
        GATEWAY_TIMEOUT(HttpServletResponse.SC_GATEWAY_TIMEOUT, "server_error", "timeout_error", "upstream_timeout");

        private final int status;
        private final String openAiType;
        private final String anthropicType;
        private final String code;

        Kind(int status, String openAiType, String anthropicType, String code) {
            this.status = status;
            this.openAiType = openAiType;
            this.anthropicType = anthropicType;
            this.code = code;
        }

        /**
         * @return the HTTP status
         */
        public int status() {
            return status;
        }
    }

    /**
     * Renders the error body.
     *
     * @param kind    the error
     * @param style   the caller's dialect ({@code null} when the path is unknown: OpenAI wording)
     * @param message human-readable text
     * @return the JSON bytes
     */
    public static byte[] body(Kind kind, ProxyEndpoint.@Nullable ApiStyle style, String message) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("type", "error");
        ObjectNode error = root.putObject("error");
        error.put("message", message);
        error.put("type", style == ProxyEndpoint.ApiStyle.ANTHROPIC ? kind.anthropicType : kind.openAiType);
        error.put("code", kind.code);
        error.putNull("param");
        return MAPPER.writeValueAsString(root).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Writes the error as the whole response. The caller makes sure nothing was committed yet.
     *
     * @param response the servlet response
     * @param kind     the error
     * @param style    the caller's dialect, if known
     * @param message  human-readable text
     * @throws IOException if the client is gone
     */
    public static void write(HttpServletResponse response, Kind kind, ProxyEndpoint.@Nullable ApiStyle style,
                             String message) throws IOException {
        byte[] body = body(kind, style, message);
        response.setStatus(kind.status());
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    /**
     * @param path      the app-relative request path
     * @param proxyRoot the normalized proxy root ({@code jmix.aibilly.proxy.path})
     * @return the dialect of the endpoint the path names, or {@code null} for an unknown path
     */
    public static ProxyEndpoint.@Nullable ApiStyle styleOf(@Nullable String path, String proxyRoot) {
        ProxyEndpoint endpoint = ProxyEndpoint.fromProxyPath(path, proxyRoot);
        return endpoint == null ? null : endpoint.style();
    }
}
