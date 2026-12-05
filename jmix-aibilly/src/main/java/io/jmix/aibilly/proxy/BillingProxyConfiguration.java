package io.jmix.aibilly.proxy;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.service.BillingQuotaService;
import io.jmix.aibilly.service.BillingSettingsProvider;
import io.jmix.aibilly.service.gateway.ContentFilterService;
import io.jmix.aibilly.service.gateway.GatewayCatalog;
import io.jmix.aibilly.service.gateway.GatewayMetrics;
import io.jmix.aibilly.service.gateway.UpstreamBudgetTracker;
import io.jmix.aibilly.service.gateway.UpstreamQuotaService;
import io.jmix.aibilly.service.BillingUsageRecorder;
import io.jmix.core.security.SystemAuthenticator;
import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;
import java.util.concurrent.Executors;

/**
 * Wires the metering proxy: its servlet at {@code <jmix.aibilly.proxy.path>/*} (default
 * {@code /v1/*}), the upstream {@link WebClient} and the scheduler its blocking servlet writes run
 * on. Always registered — with {@code jmix.aibilly.enabled=false} the authentication filter
 * answers every proxy request 404 before it reaches the servlet, so a disabled deployment exposes
 * nothing.
 */
@Configuration
public class BillingProxyConfiguration {

    private static final Logger log = LoggerFactory.getLogger(BillingProxyConfiguration.class);
    private static final int MAX_UPSTREAM_CONNECTIONS = 256;

    @Bean(name = "aibilly_ProxyIoScheduler", destroyMethod = "dispose")
    Scheduler billingProxyIoScheduler() {
        // Virtual threads: each in-flight stream holds one only while a (blocking) servlet write
        // is in progress, so many slow clients do not exhaust a bounded pool.
        return Schedulers.fromExecutorService(Executors.newVirtualThreadPerTaskExecutor(), "aibilly-proxy-io");
    }

    @Bean("aibilly_BillingUpstreamClient")
    BillingUpstreamClient billingUpstreamClient(ObjectProvider<WebClient.Builder> webClientBuilder,
                                                AibillyProperties properties) {
        AibillyProperties billing = properties;
        if (billing.isEnabled()) {
            log.info("LLM gateway enabled at {}/** (bootstrap upstream: {})", billing.getProxyPath(),
                    StringUtils.hasText(billing.getUpstreamBaseUrl()) ? billing.getUpstreamBaseUrl() : "none");
        }
        Duration timeout = billing.getRequestTimeout();
        ConnectionProvider connections = ConnectionProvider.builder("aibilly-proxy")
                .maxConnections(MAX_UPSTREAM_CONNECTIONS)
                .pendingAcquireTimeout(timeout)
                .maxIdleTime(Duration.ofSeconds(60))
                .build();
        HttpClient httpClient = HttpClient.create(connections)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) billing.getConnectTimeout().toMillis())
                .responseTimeout(timeout);
        WebClient webClient = webClientBuilder.getIfAvailable(WebClient::builder).clone()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
        return new BillingUpstreamClient(webClient);
    }

    @Bean("aibilly_ProxyConcurrencyLimiter")
    ProxyConcurrencyLimiter billingProxyConcurrencyLimiter() {
        return new ProxyConcurrencyLimiter();
    }

    @Bean("aibilly_ProxyServletRegistration")
    ServletRegistrationBean<BillingProxyServlet> billingProxyServlet(BillingUpstreamClient upstreamClient,
                                                                     BillingQuotaService quotaService,
                                                                     BillingUsageRecorder usageRecorder,
                                                                     SystemAuthenticator systemAuthenticator,
                                                                     @Qualifier("aibilly_ProxyIoScheduler") Scheduler billingProxyIoScheduler,
                                                                     AibillyProperties properties,
                                                                     BillingSettingsProvider settingsProvider,
                                                                     ProxyConcurrencyLimiter concurrencyLimiter,
                                                                     GatewayCatalog catalog,
                                                                     UpstreamQuotaService upstreamQuotaService,
                                                                     UpstreamBudgetTracker budgetTracker,
                                                                     ContentFilterService contentFilterService,
                                                                     GatewayMetrics metrics) {
        BillingProxyServlet servlet = new BillingProxyServlet(new BillingProxyServlet.Services(upstreamClient,
                quotaService, usageRecorder, systemAuthenticator, billingProxyIoScheduler, settingsProvider,
                concurrencyLimiter, catalog, upstreamQuotaService, budgetTracker, contentFilterService, metrics),
                properties);
        ServletRegistrationBean<BillingProxyServlet> registration = new ServletRegistrationBean<>(servlet, properties.getProxyPath() + "/*");
        registration.setName("aibillyProxyServlet");
        registration.setAsyncSupported(true);
        registration.setLoadOnStartup(1);
        return registration;
    }
}
