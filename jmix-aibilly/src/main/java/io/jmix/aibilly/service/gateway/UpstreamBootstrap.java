package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.entity.ModelRoute;
import io.jmix.aibilly.entity.UpstreamApiStyle;
import io.jmix.aibilly.entity.UpstreamAuthScheme;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.core.DataManager;
import io.jmix.core.UnconstrainedDataManager;
import io.jmix.core.security.SystemAuthenticator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * On the first start with the gateway enabled and no provider configured yet, creates the local
 * model server as provider {@code local} — config-managed, so its base URL and key keep coming
 * from {@code jmix.aibilly.upstream.base-url} / {@code jmix.aibilly.upstream.api-key} — and the catch-all
 * route {@code *} to it, which keeps the single-upstream behaviour until an administrator adds
 * routes. Never touches existing configuration; never fails startup.
 */
@Component("aibilly_UpstreamBootstrap")
public class UpstreamBootstrap {

    /** Code of the bootstrapped local provider. */
    public static final String LOCAL_CODE = "local";

    private static final Logger log = LoggerFactory.getLogger(UpstreamBootstrap.class);

    private final DataManager dataManager;
    private final SystemAuthenticator systemAuthenticator;
    private final AibillyProperties properties;

    public UpstreamBootstrap(DataManager dataManager, SystemAuthenticator systemAuthenticator,
                             AibillyProperties properties) {
        this.dataManager = dataManager;
        this.systemAuthenticator = systemAuthenticator;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!properties.isEnabled() || !StringUtils.hasText(properties.getUpstreamBaseUrl())) {
            return;
        }
        try {
            systemAuthenticator.runWithSystem(this::ensureLocalUpstream);
        } catch (RuntimeException e) {
            log.error("Could not create the local upstream provider: {}", e.toString());
        }
    }

    /**
     * Creates the local provider and its catch-all route if no provider exists.
     */
    public void ensureLocalUpstream() {
        UnconstrainedDataManager unconstrained = dataManager.unconstrained();
        if (!unconstrained.load(UpstreamProvider.class).all().maxResults(1).list().isEmpty()) {
            return;
        }
        UpstreamProvider local = unconstrained.create(UpstreamProvider.class);
        local.setName("Bootstrap upstream");
        local.setCode(LOCAL_CODE);
        local.setConfigManaged(true);
        local.setApiStyle(UpstreamApiStyle.BOTH);
        local.setAuthScheme(UpstreamAuthScheme.BEARER);
        local.setActive(true);
        local.setExternal(false);
        local = unconstrained.save(local);

        ModelRoute catchAll = unconstrained.create(ModelRoute.class);
        catchAll.setExposedModel(RouteTarget.CATCH_ALL);
        catchAll.setUpstream(local);
        catchAll.setActive(true);
        catchAll.setDescription("Any model no other route names goes to the bootstrap upstream");
        unconstrained.save(catchAll);
        log.info("Created upstream provider '{}' (config-managed: {}) with the catch-all route",
                LOCAL_CODE, properties.getUpstreamBaseUrl());
    }
}
