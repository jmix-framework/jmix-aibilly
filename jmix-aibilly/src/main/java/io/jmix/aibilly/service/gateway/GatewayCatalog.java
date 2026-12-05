package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.entity.ModelRoute;
import io.jmix.aibilly.entity.UpstreamAccess;
import io.jmix.aibilly.entity.UpstreamApiStyle;
import io.jmix.aibilly.entity.UpstreamAuthScheme;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.core.DataManager;
import io.jmix.core.FetchPlan;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Routing and access: maps a requested model to a {@link ModelRoute} (exact exposed id, else the
 * {@code *} catch-all), checks that the route and its provider are active and speak the
 * endpoint's dialect, and decides whether the subject may use it — local providers are open to
 * everyone unless an {@link UpstreamAccess} row denies them; external ones need an explicit
 * non-denied grant. The matching grant also carries the subject's per-provider quotas
 * (a route-specific row wins over a provider-wide one).
 * <p>
 * Reads unconstrained (the caller is an API token, not a Jmix user); the tables are small and
 * read per request, so admin changes apply at once.
 */
@Component("aibilly_GatewayCatalog")
public class GatewayCatalog {

    private static final Logger log = LoggerFactory.getLogger(GatewayCatalog.class);

    private final DataManager dataManager;
    private final SecretCipher secretCipher;
    private final AibillyProperties properties;

    public GatewayCatalog(DataManager dataManager, SecretCipher secretCipher, AibillyProperties properties) {
        this.dataManager = dataManager;
        this.secretCipher = secretCipher;
        this.properties = properties;
    }

    /**
     * @param model     the model the client requested ({@code null} if none)
     * @param anthropic whether the endpoint is {@code /v1/messages}
     * @param identity  the caller
     * @return where the request goes, or why not
     */
    public RouteDecision route(@Nullable String model, boolean anthropic, ApiTokenIdentity identity) {
        List<ModelRoute> routes = activeRoutes();
        ModelRoute route = routes.stream().filter(r -> Objects.equals(r.getExposedModel(), model)).findFirst()
                .orElseGet(() -> routes.stream().filter(r -> RouteTarget.CATCH_ALL.equals(r.getExposedModel()))
                        .findFirst().orElse(null));
        if (route == null) {
            return RouteDecision.refused(RouteDecision.Outcome.UNKNOWN_MODEL, null, null);
        }
        UpstreamTarget upstream = target(route.getUpstream());
        RouteTarget routeTarget = target(route);
        if (!upstream.supports(anthropic)) {
            return RouteDecision.refused(RouteDecision.Outcome.UNSUPPORTED_ENDPOINT, routeTarget, upstream);
        }
        Access access = access(identity, route);
        if (!access.allowed()) {
            return RouteDecision.refused(RouteDecision.Outcome.DENIED, routeTarget, upstream);
        }
        UpstreamAccess grant = access.grant();
        long tokenQuota = grant != null && grant.getMonthlyTokenQuota() != null ? Math.max(0L, grant.getMonthlyTokenQuota()) : 0L;
        BigDecimal costQuota = grant != null && grant.getMonthlyCostQuota() != null
                && grant.getMonthlyCostQuota().signum() > 0 ? grant.getMonthlyCostQuota() : null;
        return new RouteDecision(RouteDecision.Outcome.ROUTED, routeTarget, upstream, tokenQuota, costQuota);
    }

    /**
     * The routes the subject may use, for {@code GET /v1/models}: explicit routes first (sorted),
     * the catch-all last if usable.
     *
     * @param identity the caller
     * @return usable routes with their providers
     */
    public List<RouteDecision> usableRoutes(ApiTokenIdentity identity) {
        List<RouteDecision> result = new ArrayList<>();
        for (ModelRoute route : activeRoutes()) {
            if (access(identity, route).allowed()) {
                result.add(new RouteDecision(RouteDecision.Outcome.ROUTED, target(route), target(route.getUpstream()), 0L, null));
            }
        }
        result.sort(Comparator.comparing((RouteDecision d) -> Objects.requireNonNull(d.route()).catchAll())
                .thenComparing(d -> Objects.requireNonNull(d.route()).exposedModel()));
        return result;
    }

    private List<ModelRoute> activeRoutes() {
        return dataManager.unconstrained().load(ModelRoute.class)
                .query("select r from aibilly_ModelRoute r where r.active = true and r.upstream.active = true")
                .fetchPlan(fp -> fp.addFetchPlan(FetchPlan.BASE).add("upstream", FetchPlan.BASE))
                .list();
    }

    private record Access(boolean allowed, @Nullable UpstreamAccess grant) {
    }

    private Access access(ApiTokenIdentity identity, ModelRoute route) {
        UpstreamProvider upstream = route.getUpstream();
        List<UpstreamAccess> rows = identity.isApplication()
                ? dataManager.unconstrained().load(UpstreamAccess.class)
                .query("select a from aibilly_UpstreamAccess a where a.application.id = :subject and a.upstream.id = :upstream")
                .parameter("subject", identity.applicationId())
                .parameter("upstream", upstream.getId())
                .fetchPlan(fp -> fp.addFetchPlan(FetchPlan.BASE).add("route", FetchPlan.INSTANCE_NAME))
                .list()
                : dataManager.unconstrained().load(UpstreamAccess.class)
                .query("select a from aibilly_UpstreamAccess a where a.username = :subject and a.upstream.id = :upstream")
                .parameter("subject", identity.username())
                .parameter("upstream", upstream.getId())
                .fetchPlan(fp -> fp.addFetchPlan(FetchPlan.BASE).add("route", FetchPlan.INSTANCE_NAME))
                .list();
        List<UpstreamAccess> applicable = rows.stream()
                .filter(a -> a.getRoute() == null || a.getRoute().getId().equals(route.getId()))
                .toList();
        if (applicable.stream().anyMatch(a -> Boolean.TRUE.equals(a.getDenied()))) {
            return new Access(false, null);
        }
        UpstreamAccess grant = applicable.stream().filter(a -> a.getRoute() != null).findFirst()
                .orElseGet(() -> applicable.stream().findFirst().orElse(null));
        boolean allowed = grant != null || !Boolean.TRUE.equals(upstream.getExternal());
        return new Access(allowed, grant);
    }

    private RouteTarget target(ModelRoute route) {
        return new RouteTarget(route.getId(), route.getExposedModel(),
                StringUtils.hasText(route.getUpstreamModel()) ? route.getUpstreamModel() : null,
                route.getMaxOutputTokens(), route.getMaxConcurrentRequests(), route.getLoopGuardEnabled());
    }

    /**
     * @param provider a provider row
     * @return its call target, secret decrypted (config-managed: from the properties)
     */
    public UpstreamTarget target(UpstreamProvider provider) {
        boolean configManaged = Boolean.TRUE.equals(provider.getConfigManaged());
        AibillyProperties billing = properties;
        String baseUrl = configManaged ? billing.getUpstreamBaseUrl() : String.valueOf(provider.getBaseUrl());
        String secret = null;
        if (configManaged) {
            secret = StringUtils.hasText(billing.getUpstreamApiKey()) ? billing.getUpstreamApiKey() : null;
        } else if (StringUtils.hasText(provider.getSecretCiphertext())) {
            try {
                secret = secretCipher.decrypt(provider.getSecretCiphertext());
            } catch (IllegalStateException e) {
                log.error("Secret of upstream provider {} cannot be decrypted: {}", provider.getCode(), e.getMessage());
            }
        }
        boolean external = Boolean.TRUE.equals(provider.getExternal());
        return new UpstreamTarget(provider.getId(), provider.getCode(),
                baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl,
                provider.getApiStyle() != null ? provider.getApiStyle() : UpstreamApiStyle.BOTH,
                provider.getAuthScheme() != null ? provider.getAuthScheme() : UpstreamAuthScheme.BEARER,
                provider.getAuthHeaderName(), secret, external,
                external || Boolean.TRUE.equals(provider.getContentFilterEnabled()),
                external && Boolean.TRUE.equals(provider.getResponseFilterEnabled()),
                provider.getTimeoutSeconds(), provider.getPromptPricePerMillion(),
                provider.getCompletionPricePerMillion(), provider.getMonthlyBudget());
    }
}
