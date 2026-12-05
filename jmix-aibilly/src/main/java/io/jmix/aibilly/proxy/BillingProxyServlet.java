package io.jmix.aibilly.proxy;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.BillingPricing;
import io.jmix.aibilly.service.BillingQuotaService;
import io.jmix.aibilly.service.BillingSettingsProvider;
import io.jmix.aibilly.service.BillingUsageRecorder;
import io.jmix.aibilly.service.MeteredRequest;
import io.jmix.aibilly.service.ProxyLimits;
import io.jmix.aibilly.service.QuotaStatus;
import io.jmix.aibilly.service.gateway.ContentFilter;
import io.jmix.aibilly.service.gateway.ContentFilterService;
import io.jmix.aibilly.service.gateway.GatewayCatalog;
import io.jmix.aibilly.service.gateway.GatewayMetrics;
import io.jmix.aibilly.service.gateway.RouteDecision;
import io.jmix.aibilly.service.gateway.RouteTarget;
import io.jmix.aibilly.service.gateway.UpstreamBudgetTracker;
import io.jmix.aibilly.service.gateway.UpstreamQuotaService;
import io.jmix.aibilly.service.gateway.UpstreamTarget;
import io.jmix.core.security.SystemAuthenticator;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import reactor.core.scheduler.Scheduler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * The gateway's servlet, mapped at {@code <jmix.aibilly.proxy.path>/*} (default {@code /v1/*}) beside (not under) Spring MVC and Vaadin. Runs
 * after {@code BillingProxySecurityConfiguration}'s chain has authenticated the API token and put
 * its {@link ApiTokenIdentity} on the request.
 * <p>
 * On the servlet thread it only does the bounded work, in this order: resolve the endpoint, read
 * the body, route the requested model ({@link GatewayCatalog}: 404 unknown model, 403 not
 * allowed), the provider's monthly budget (429 for everyone), the subject's monthly quota and
 * its per-provider quotas (429), the content filter ({@link ContentFilter}: 400 on a BLOCK rule,
 * redaction otherwise), the body rewrites ({@link ProxyRequestBody}: upstream model name, output
 * cap, usage reporting), and the concurrency slots ({@link ProxyConcurrencyLimiter}: per subject,
 * per route, global — 429 with {@code Retry-After}, never queued). It then switches the request to
 * async mode and hands it to a {@link ProxyExchange}. {@code GET /v1/models} is answered here from
 * the routes the caller may use.
 */
public class BillingProxyServlet extends HttpServlet {

    /**
     * Request attribute the authentication filter stores the token's identity under.
     */
    public static final String IDENTITY_ATTRIBUTE = BillingProxyServlet.class.getName() + ".identity";

    /**
     * {@code Retry-After} sent with a concurrency 429.
     */
    static final int RETRY_AFTER_SECONDS = 5;

    private static final Logger log = LoggerFactory.getLogger(BillingProxyServlet.class);
    private static final JsonMapper MAPPER = JsonMapper.shared();
    private static final Duration MODELS_TIMEOUT = Duration.ofSeconds(10);

    /**
     * The collaborators, bundled to keep the constructor readable.
     *
     * @param upstreamClient       upstream HTTP
     * @param quotaService         monthly subject quota
     * @param usageRecorder        usage ledger
     * @param systemAuthenticator  system context for data reads
     * @param ioScheduler          blocking-write scheduler
     * @param settingsProvider     runtime settings and prices
     * @param concurrencyLimiter   in-flight limits
     * @param catalog              routing and access
     * @param upstreamQuotaService per-provider quotas
     * @param budgetTracker        per-provider budgets
     * @param contentFilterService content filters
     * @param metrics              meters
     */
    public record Services(BillingUpstreamClient upstreamClient, BillingQuotaService quotaService,
                           BillingUsageRecorder usageRecorder, SystemAuthenticator systemAuthenticator,
                           Scheduler ioScheduler, BillingSettingsProvider settingsProvider,
                           ProxyConcurrencyLimiter concurrencyLimiter, GatewayCatalog catalog,
                           UpstreamQuotaService upstreamQuotaService, UpstreamBudgetTracker budgetTracker,
                           ContentFilterService contentFilterService, GatewayMetrics metrics) {
    }

    private final transient Services services;
    private final long maxRequestBytes;
    private final String endUserHeader;

    public BillingProxyServlet(Services services, AibillyProperties properties) {
        this.services = services;
        this.maxRequestBytes = properties.getMaxRequestSize().toBytes();
        this.endUserHeader = properties.getProxy().getEndUserHeader().strip();
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = pathWithinApplication(request);
        ProxyEndpoint endpoint = ProxyEndpoint.fromSubPath(request.getPathInfo());
        if (endpoint == null) {
            ProxyErrors.write(response, ProxyErrors.Kind.NOT_FOUND, null, "Unknown API path: " + path);
            return;
        }
        if (!endpoint.method().equals(request.getMethod())) {
            response.setHeader(HttpHeaders.ALLOW, endpoint.method());
            ProxyErrors.write(response, ProxyErrors.Kind.METHOD_NOT_ALLOWED, endpoint.style(),
                    endpoint.path() + " accepts " + endpoint.method() + " only");
            return;
        }
        if (!(request.getAttribute(IDENTITY_ATTRIBUTE) instanceof ApiTokenIdentity authenticated)) {
            ProxyErrors.write(response, ProxyErrors.Kind.UNAUTHORIZED, endpoint.style(), "Missing API token");
            return;
        }
        if (endpoint == ProxyEndpoint.MODELS) {
            serveModels(authenticated, response);
            return;
        }
        OffsetDateTime requestedAt = OffsetDateTime.now(ZoneOffset.UTC);
        long startNanos = System.nanoTime();
        String subjectType = authenticated.isApplication() ? "application" : "user";

        byte[] body = readBody(request);
        ApiTokenIdentity identity = attributeEndUser(authenticated, request, body);
        if (body == null) {
            ProxyErrors.write(response, ProxyErrors.Kind.PAYLOAD_TOO_LARGE, endpoint.style(),
                    "Request body exceeds " + maxRequestBytes + " bytes");
            recordRejected(endpoint, identity, requestedAt, startNanos, null, null, ProxyErrors.Kind.PAYLOAD_TOO_LARGE);
            return;
        }
        String requestedModel = ProxyRequestBody.requestedModel(body);

        RouteDecision decision = services.systemAuthenticator().withSystem(() ->
                services.catalog().route(requestedModel, endpoint == ProxyEndpoint.MESSAGES, identity));
        if (decision.outcome() != RouteDecision.Outcome.ROUTED) {
            refuseRoute(endpoint, identity, requestedModel, decision, response, requestedAt, startNanos);
            return;
        }
        UpstreamTarget upstream = Objects.requireNonNull(decision.upstream());
        RouteTarget route = Objects.requireNonNull(decision.route());

        if (budgetExhausted(upstream)) {
            services.metrics().quotaRejected(upstream.code(), subjectType, "budget");
            ProxyErrors.write(response, ProxyErrors.Kind.BUDGET_EXCEEDED, endpoint.style(),
                    "The monthly budget of upstream '" + upstream.code() + "' is used up; it is unavailable until next month");
            recordRejected(endpoint, identity, requestedAt, startNanos, requestedModel, upstream, ProxyErrors.Kind.BUDGET_EXCEEDED);
            return;
        }
        QuotaStatus quota = checkQuota(identity);
        if (quota != null && quota.exhausted()) {
            services.metrics().quotaRejected(upstream.code(), subjectType, "subject");
            ProxyErrors.write(response, ProxyErrors.Kind.QUOTA_EXCEEDED, endpoint.style(),
                    (identity.isApplication() ? "Application monthly token quota exhausted: " : "Monthly token quota exhausted: ")
                            + quota.usedTokens() + " of " + quota.quota() + " tokens used this month (UTC)");
            recordRejected(endpoint, identity, requestedAt, startNanos, requestedModel, upstream, ProxyErrors.Kind.QUOTA_EXCEEDED);
            return;
        }
        String upstreamQuota = checkUpstreamQuota(identity, decision);
        if (upstreamQuota != null) {
            services.metrics().quotaRejected(upstream.code(), subjectType, upstreamQuota);
            ProxyErrors.write(response, ProxyErrors.Kind.QUOTA_EXCEEDED, endpoint.style(),
                    "Monthly " + ("upstream_cost".equals(upstreamQuota) ? "cost" : "token")
                            + " quota on upstream '" + upstream.code() + "' exhausted");
            recordRejected(endpoint, identity, requestedAt, startNanos, requestedModel, upstream, ProxyErrors.Kind.QUOTA_EXCEEDED);
            return;
        }

        ProxyLimits limits = effectiveLimits(readLimits(), route);
        ContentFilter requestFilter = services.systemAuthenticator().withSystem(() ->
                services.contentFilterService().requestFilter(upstream));
        ProxyRequestBody.Prepared prepared = ProxyRequestBody.prepare(endpoint, body, limits.maxOutputTokens(),
                route.upstreamModel(), requestFilter);
        if (prepared.blockedBy() != null) {
            services.metrics().contentFilterHit(upstream.code(), prepared.blockedBy(), "block", "request", 1);
            log.warn("Content filter rule {} blocked a request of {} to upstream {}",
                    prepared.blockedBy(), identity.subjectLabel(), upstream.code());
            ProxyErrors.write(response, ProxyErrors.Kind.CONTENT_BLOCKED, endpoint.style(),
                    "The request was blocked by content filter rule '" + prepared.blockedBy()
                            + "'. Remove the sensitive data and retry.");
            recordRejected(endpoint, identity, requestedAt, startNanos, requestedModel, upstream, ProxyErrors.Kind.CONTENT_BLOCKED);
            return;
        }
        prepared.filterHits().forEach((rule, n) -> {
            services.metrics().contentFilterHit(upstream.code(), rule, "redact", "request", n);
            log.warn("Content filter rule {} redacted {} match(es) in a request of {} to upstream {}",
                    rule, n, identity.subjectLabel(), upstream.code());
        });

        ProxyConcurrencyLimiter.Permit permit = acquire(identity, route, limits, endpoint, response);
        if (permit == null) {
            recordRejected(endpoint, identity, requestedAt, startNanos, requestedModel, upstream, ProxyErrors.Kind.CONCURRENCY_LIMIT);
            return;
        }
        try {
            BillingPricing pricing = services.settingsProvider().current();
            ContentFilter responseFilter = services.systemAuthenticator().withSystem(() ->
                    services.contentFilterService().responseFilter(upstream));
            GatewayMetrics.Labels labels = new GatewayMetrics.Labels(upstream.code(), route.exposedModel(), subjectType,
                    identity.isApplication() ? String.valueOf(identity.applicationCode()) : "none");
            AsyncContext asyncContext = request.startAsync(request, response);
            asyncContext.setTimeout(0);
            ProxyExchange exchange = new ProxyExchange(asyncContext, response, new ExchangeContext(endpoint, identity,
                    prepared, limits, upstream, route, responseFilter, pricing, labels, requestedAt, startNanos, permit,
                    services.usageRecorder(), services.metrics(), services.budgetTracker()));
            Duration timeout = upstream.timeoutSeconds() != null && upstream.timeoutSeconds() > 0
                    ? Duration.ofSeconds(upstream.timeoutSeconds())
                    : limits.upstreamTimeoutSeconds() > 0 ? Duration.ofSeconds(limits.upstreamTimeoutSeconds()) : null;
            exchange.start(services.upstreamClient().exchange(upstream, endpoint, request.getQueryString(),
                    clientHeaders(request), prepared.body(), timeout), services.ioScheduler());
        } catch (RuntimeException e) {
            permit.release();
            throw e;
        }
    }

    private void refuseRoute(ProxyEndpoint endpoint, ApiTokenIdentity identity, @Nullable String model,
                             RouteDecision decision, HttpServletResponse response, OffsetDateTime requestedAt,
                             long startNanos) throws IOException {
        UpstreamTarget upstream = decision.upstream();
        String code = upstream != null ? upstream.code() : "none";
        services.metrics().routeRefused(code, decision.outcome().name().toLowerCase(java.util.Locale.ROOT));
        ProxyErrors.Kind kind;
        String message;
        switch (decision.outcome()) {
            case DENIED -> {
                kind = ProxyErrors.Kind.ACCESS_DENIED;
                message = "You are not allowed to use model '" + model + "'";
            }
            case UNSUPPORTED_ENDPOINT -> {
                kind = ProxyErrors.Kind.MODEL_NOT_FOUND;
                message = "Model '" + model + "' is not served on " + endpoint.path();
            }
            default -> {
                kind = ProxyErrors.Kind.MODEL_NOT_FOUND;
                message = "The model '" + model + "' does not exist or is not available";
            }
        }
        ProxyErrors.write(response, kind, endpoint.style(), message);
        recordRejected(endpoint, identity, requestedAt, startNanos, model, upstream, kind);
    }

    private ProxyConcurrencyLimiter.@Nullable Permit acquire(ApiTokenIdentity identity, RouteTarget route,
                                                            ProxyLimits limits, ProxyEndpoint endpoint,
                                                            HttpServletResponse response) throws IOException {
        int subjectLimit = limits.concurrencyLimitFor(identity);
        ProxyConcurrencyLimiter.Attempt attempt = services.concurrencyLimiter().tryAcquire(identity.subjectKey(),
                subjectLimit, limits.maxConcurrentGlobal());
        String message = null;
        String scope = null;
        if (attempt.permit() == null) {
            boolean perSubject = attempt.rejection() == ProxyConcurrencyLimiter.Rejection.USER;
            scope = perSubject ? "subject" : "global";
            message = perSubject
                    ? "Too many concurrent requests: at most " + subjectLimit + " request(s) per "
                    + (identity.isApplication() ? "application" : "user")
                    + " may be in progress at a time. Wait for the running one to finish."
                    : "The model server is busy: at most " + limits.maxConcurrentGlobal()
                    + " request(s) may be in progress at a time across all users. Retry shortly.";
        }
        ProxyConcurrencyLimiter.Permit subjectPermit = attempt.permit();
        ProxyConcurrencyLimiter.Permit routePermit = null;
        Integer routeLimit = route.maxConcurrentRequests();
        if (subjectPermit != null && routeLimit != null && routeLimit > 0) {
            ProxyConcurrencyLimiter.Attempt routeAttempt = services.concurrencyLimiter()
                    .tryAcquire("route:" + route.id(), routeLimit, 0);
            if (routeAttempt.permit() == null) {
                subjectPermit.release();
                subjectPermit = null;
                scope = "route";
                message = "Model '" + route.exposedModel() + "' is busy: at most " + routeLimit
                        + " request(s) may be in progress on it at a time. Retry shortly.";
            } else {
                routePermit = routeAttempt.permit();
            }
        }
        if (subjectPermit == null) {
            services.metrics().concurrencyRejected(Objects.requireNonNull(scope));
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
            ProxyErrors.write(response, ProxyErrors.Kind.CONCURRENCY_LIMIT, endpoint.style(), Objects.requireNonNull(message));
            return null;
        }
        return services.concurrencyLimiter().combine(subjectPermit, routePermit);
    }

    /**
     * {@code GET /v1/models}: the routes the caller may use (explicit ones by their exposed id;
     * for a usable catch-all route, the provider's own list as well).
     */
    private void serveModels(ApiTokenIdentity identity, HttpServletResponse response) throws IOException {
        var routes = services.systemAuthenticator().withSystem(() -> services.catalog().usableRoutes(identity));
        ObjectNode root = MAPPER.createObjectNode();
        root.put("object", "list");
        ArrayNode data = root.putArray("data");
        Set<String> seen = new LinkedHashSet<>();
        long created = System.currentTimeMillis() / 1000L;
        for (RouteDecision decision : routes) {
            RouteTarget route = Objects.requireNonNull(decision.route());
            UpstreamTarget upstream = Objects.requireNonNull(decision.upstream());
            if (route.catchAll()) {
                byte[] upstreamModels = services.upstreamClient().models(upstream, MODELS_TIMEOUT).block(MODELS_TIMEOUT);
                if (upstreamModels != null) {
                    try {
                        for (JsonNode model : MAPPER.readTree(upstreamModels).path("data")) {
                            String id = model.path("id").asString("");
                            if (!id.isEmpty() && seen.add(id)) {
                                data.addObject().put("id", id).put("object", "model").put("created", created)
                                        .put("owned_by", upstream.code());
                            }
                        }
                    } catch (JacksonException e) {
                        log.debug("Model list of upstream {} is not JSON", upstream.code());
                    }
                }
            } else if (seen.add(route.exposedModel())) {
                data.addObject().put("id", route.exposedModel()).put("object", "model").put("created", created)
                        .put("owned_by", upstream.code());
            }
        }
        byte[] bytes = MAPPER.writeValueAsString(root).getBytes(StandardCharsets.UTF_8);
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
        response.flushBuffer();
    }

    private static ProxyLimits effectiveLimits(ProxyLimits base, RouteTarget route) {
        return new ProxyLimits(
                route.maxOutputTokens() != null ? Math.max(0L, route.maxOutputTokens()) : base.maxOutputTokens(),
                route.loopGuardEnabled() != null ? route.loopGuardEnabled() : base.loopGuardEnabled(),
                base.loopGuardTailChars(), base.loopGuardMinRepeats(), base.maxConcurrentPerSubject(),
                base.maxConcurrentPerApplication(), base.maxConcurrentGlobal(), base.upstreamTimeoutSeconds());
    }

    private boolean budgetExhausted(UpstreamTarget upstream) {
        try {
            return services.budgetTracker().exhausted(upstream);
        } catch (RuntimeException e) {
            log.warn("Budget check of upstream {} failed, letting the request through: {}", upstream.code(), e.toString());
            return false;
        }
    }

    /**
     * Fails open: a quota lookup that cannot be made (database hiccup) lets the request through
     * rather than refusing every caller.
     */
    private @Nullable QuotaStatus checkQuota(ApiTokenIdentity identity) {
        try {
            return services.systemAuthenticator().withSystem(() -> services.quotaService().currentStatus(identity));
        } catch (RuntimeException e) {
            log.warn("Quota check for API token {} failed, letting the request through: {}",
                    identity.tokenPrefix(), e.toString());
            return null;
        }
    }

    private @Nullable String checkUpstreamQuota(ApiTokenIdentity identity, RouteDecision decision) {
        try {
            return services.systemAuthenticator().withSystem(() ->
                    services.upstreamQuotaService().exhausted(identity, decision));
        } catch (RuntimeException e) {
            log.warn("Upstream quota check for API token {} failed, letting the request through: {}",
                    identity.tokenPrefix(), e.toString());
            return null;
        }
    }

    /**
     * Reads the runtime protections; falls back to the declared defaults if the settings cannot
     * be read, so a database hiccup never removes the safety limits.
     */
    private ProxyLimits readLimits() {
        try {
            return services.settingsProvider().limits();
        } catch (RuntimeException e) {
            log.warn("Reading the billing proxy limits failed, using the defaults: {}", e.toString());
            return ProxyLimits.DEFAULTS;
        }
    }

    private void recordRejected(ProxyEndpoint endpoint, ApiTokenIdentity identity, OffsetDateTime requestedAt,
                                long startNanos, @Nullable String model, @Nullable UpstreamTarget upstream,
                                ProxyErrors.Kind kind) {
        if (!endpoint.metered()) {
            return;
        }
        Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
        services.metrics().requestFinished(new GatewayMetrics.Labels(upstream != null ? upstream.code() : "none",
                        "none", identity.isApplication() ? "application" : "user",
                        identity.isApplication() ? String.valueOf(identity.applicationCode()) : "none"),
                kind.status(), false, 0L, 0L, 0d, duration);
        services.usageRecorder().record(new MeteredRequest(identity.tokenId(), identity.username(),
                identity.applicationId(), requestedAt, endpoint.path(), model, 0L, 0L, false, kind.status(),
                duration.toMillis(), false, false, false, false,
                upstream != null ? upstream.id() : null, BigDecimal.ZERO, 0, identity.endUser()));
    }

    /**
     * Names the end user of an application's request: the configured header, else the body's
     * {@code user} (OpenAI) / {@code metadata.user_id} (Anthropic). Personal tokens ignore both.
     */
    private ApiTokenIdentity attributeEndUser(ApiTokenIdentity identity, HttpServletRequest request,
                                              byte @Nullable [] body) {
        if (!identity.isApplication()) {
            return identity;
        }
        String fromHeader = endUserHeader.isEmpty() ? null : ApiTokenIdentity.normalizeEndUser(request.getHeader(endUserHeader));
        if (fromHeader != null) {
            return identity.withEndUser(fromHeader);
        }
        return identity.withEndUser(body == null ? null : ProxyRequestBody.endUser(body));
    }

    private byte @Nullable [] readBody(HttpServletRequest request) throws IOException {
        long declared = request.getContentLengthLong();
        if (declared > maxRequestBytes) {
            return null;
        }
        try (InputStream in = request.getInputStream()) {
            byte[] body = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxRequestBytes + 1));
            return body.length > maxRequestBytes ? null : body;
        }
    }

    private HttpHeaders clientHeaders(HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        for (String name : Collections.list(request.getHeaderNames())) {
            if (!endUserHeader.isEmpty() && endUserHeader.equalsIgnoreCase(name)) {
                continue;
            }
            for (String value : Collections.list(request.getHeaders(name))) {
                headers.add(name, value);
            }
        }
        return headers;
    }

    /**
     * @param request the request
     * @return its path without the servlet context path
     */
    public static String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length())
                : uri;
    }
}
