package io.jmix.aibilly.security;

import io.jmix.aibilly.proxy.BillingProxyServlet;
import io.jmix.aibilly.proxy.ProxyEndpoint;
import io.jmix.aibilly.proxy.ProxyErrors;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.ApiTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Authenticates a metering-proxy request by its API token (personal or application): {@code Authorization: Bearer
 * <token>} (OpenAI style) or {@code x-api-key: <token>} (Anthropic style). A valid token puts
 * its {@link ApiTokenIdentity} on the request for the proxy servlet and runs the rest of the
 * chain as that token's owner (a bare principal with no authorities — the proxy does its data
 * access as the system user, never as this principal).
 * <p>
 * With the proxy disabled every request is answered 404, before any token is looked at. A
 * missing, unknown, revoked or expired token is answered 401 with the proxy's error body; the
 * reasons are deliberately not told apart.
 */
public class ApiTokenAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiTokenAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String API_KEY_HEADER = "x-api-key";

    private final ApiTokenService apiTokenService;
    private final BooleanSupplier enabled;
    private final String proxyRoot;

    /**
     * @param apiTokenService resolves tokens
     * @param enabled         the proxy's master switch
     */
    public ApiTokenAuthenticationFilter(ApiTokenService apiTokenService, BooleanSupplier enabled) {
        this(apiTokenService, enabled, ProxyEndpoint.UPSTREAM_ROOT);
    }

    /**
     * @param apiTokenService resolves tokens
     * @param enabled         the proxy's master switch
     * @param proxyRoot       the normalized proxy root ({@code jmix.aibilly.proxy.path})
     */
    public ApiTokenAuthenticationFilter(ApiTokenService apiTokenService, BooleanSupplier enabled, String proxyRoot) {
        this.apiTokenService = apiTokenService;
        this.enabled = enabled;
        this.proxyRoot = proxyRoot;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = BillingProxyServlet.pathWithinApplication(request);
        if (!enabled.getAsBoolean()) {
            ProxyErrors.write(response, ProxyErrors.Kind.NOT_FOUND, ProxyErrors.styleOf(path, proxyRoot),
                    "The API is not enabled on this server");
            return;
        }
        String token = extractToken(request);
        Optional<ApiTokenIdentity> identity = token == null ? Optional.empty() : apiTokenService.authenticate(token);
        if (identity.isEmpty()) {
            log.debug("Rejected an API request to {} from {}: {}", path, request.getRemoteAddr(),
                    token == null ? "no token" : "invalid token");
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            ProxyErrors.write(response, ProxyErrors.Kind.UNAUTHORIZED, ProxyErrors.styleOf(path, proxyRoot),
                    token == null
                            ? "Missing API token: send it as 'Authorization: Bearer <token>' or 'x-api-key: <token>'"
                            : "Invalid API token (unknown, revoked or expired)");
            return;
        }
        ApiTokenIdentity resolved = identity.get();
        apiTokenService.markUsed(resolved);
        request.setAttribute(BillingProxyServlet.IDENTITY_ATTRIBUTE, resolved);

        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(resolved.subjectLabel(), null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    /**
     * @param request the request
     * @return the presented token: the {@code Bearer} credential, else {@code x-api-key}; or
     * {@code null} when neither is present
     */
    static @Nullable String extractToken(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String value = authorization.substring(BEARER_PREFIX.length()).trim();
            if (!value.isEmpty()) {
                return value;
            }
        }
        String apiKey = request.getHeader(API_KEY_HEADER);
        return StringUtils.hasText(apiKey) ? apiKey.trim() : null;
    }
}
