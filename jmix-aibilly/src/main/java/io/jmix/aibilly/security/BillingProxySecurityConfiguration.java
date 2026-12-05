package io.jmix.aibilly.security;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.proxy.BillingProxyServlet;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.core.JmixSecurityFilterChainOrder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Puts the metering proxy ({@code jmix.aibilly.proxy.path}, default {@code /v1}, and everything
 * below it) behind its own stateless chain that authenticates an API token
 * ({@link ApiTokenAuthenticationFilter}) — no session, no CSRF (an API client presents none), no
 * anonymous fallback. The chain matches only the proxy path and is ordered ahead of the Jmix /
 * Vaadin catch-all chains, so it coexists with the host application's own chains as long as their
 * paths do not overlap. The filter is built here, not declared as a bean, so Boot does not also
 * register it as a servlet filter for every request.
 */
@Configuration
public class BillingProxySecurityConfiguration {

    /**
     * Order of the proxy chain: before Jmix's {@code CUSTOM} slot used by application chains.
     */
    public static final int ORDER = JmixSecurityFilterChainOrder.CUSTOM - 30;

    @Bean("aibilly_ProxySecurityFilterChain")
    @Order(ORDER)
    SecurityFilterChain aibillyProxyFilterChain(HttpSecurity http, ApiTokenService apiTokenService,
                                                AibillyProperties properties) {
        boolean enabled = properties.isEnabled();
        String root = properties.getProxyPath();
        ApiTokenAuthenticationFilter tokenFilter =
                new ApiTokenAuthenticationFilter(apiTokenService, () -> enabled, root);

        http.securityMatcher(proxyRequestMatcher(root))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                .csrf(AbstractHttpConfigurer::disable)
                .anonymous(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(tokenFilter, AuthorizationFilter.class);
        return http.build();
    }

    /**
     * Matches {@code <root>} and {@code <root>/...} (app-relative).
     *
     * @param root the normalized proxy root, e.g. {@code /v1}
     * @return the matcher
     */
    static RequestMatcher proxyRequestMatcher(String root) {
        return request -> {
            String path = BillingProxyServlet.pathWithinApplication(request);
            return path.equals(root) || path.startsWith(root + "/");
        };
    }
}
