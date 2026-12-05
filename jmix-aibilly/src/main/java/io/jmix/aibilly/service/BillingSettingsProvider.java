package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.BillingModelPrice;
import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.core.DataManager;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.security.SystemAuthenticator;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Reads {@link BillingSettings} (jmix-appsettings) under the system user — prices and the
 * default quota ({@link #current()}), and the proxy protections ({@link #limits()}) — so the proxy (whose
 * caller is not a Jmix user) and the chat user's cabinet both see prices and the default quota
 * without any role granting the settings entity — the same approach as the chat notice
 *.
 */
@Component("aibilly_BillingSettingsProvider")
public class BillingSettingsProvider {

    private final AppSettings appSettings;
    private final SystemAuthenticator systemAuthenticator;
    private final DataManager dataManager;

    public BillingSettingsProvider(AppSettings appSettings, SystemAuthenticator systemAuthenticator,
                                   DataManager dataManager) {
        this.appSettings = appSettings;
        this.systemAuthenticator = systemAuthenticator;
        this.dataManager = dataManager;
    }

    /**
     * @return the current prices (with the per-model overrides) and default quotas, with nulls
     * normalized to zero / "USD"
     */
    public BillingPricing current() {
        return systemAuthenticator.withSystem(() -> {
            BillingSettings settings = appSettings.load(BillingSettings.class);
            Map<String, BillingPricing.ModelPrice> modelPrices = new HashMap<>();
            for (BillingModelPrice price : dataManager.unconstrained().load(BillingModelPrice.class).all().list()) {
                modelPrices.put(price.getModel(), new BillingPricing.ModelPrice(
                        orZero(price.getPromptPricePerMillion()), orZero(price.getCompletionPricePerMillion())));
            }
            Map<UUID, BillingPricing.ModelPrice> upstreamPrices = new HashMap<>();
            for (UpstreamProvider provider : dataManager.unconstrained().load(UpstreamProvider.class).all().list()) {
                if (provider.getPromptPricePerMillion() != null || provider.getCompletionPricePerMillion() != null) {
                    upstreamPrices.put(provider.getId(), new BillingPricing.ModelPrice(
                            provider.getPromptPricePerMillion(), provider.getCompletionPricePerMillion()));
                }
            }
            return new BillingPricing(
                    orZero(settings.getPromptPricePerMillion()),
                    orZero(settings.getCompletionPricePerMillion()),
                    settings.getCurrency() == null || settings.getCurrency().isBlank() ? "USD" : settings.getCurrency(),
                    nonNegative(settings.getDefaultMonthlyTokenQuota()),
                    nonNegative(settings.getDefaultApplicationMonthlyTokenQuota()),
                    Map.copyOf(modelPrices), Map.copyOf(upstreamPrices));
        });
    }

    /**
     * @return the proxy's protections (output cap, loop guard, concurrency limits), with nulls
     * and nonsense normalized to the declared defaults
     */
    public ProxyLimits limits() {
        BillingSettings s = systemAuthenticator.withSystem(() -> appSettings.load(BillingSettings.class));
        ProxyLimits d = ProxyLimits.DEFAULTS;
        return new ProxyLimits(
                s.getMaxOutputTokens() == null ? d.maxOutputTokens() : Math.max(0L, s.getMaxOutputTokens()),
                s.getLoopGuardEnabled() == null ? d.loopGuardEnabled() : s.getLoopGuardEnabled(),
                s.getLoopGuardTailChars() == null || s.getLoopGuardTailChars() < 20
                        ? d.loopGuardTailChars() : s.getLoopGuardTailChars(),
                s.getLoopGuardMinRepeats() == null || s.getLoopGuardMinRepeats() < 1
                        ? d.loopGuardMinRepeats() : s.getLoopGuardMinRepeats(),
                s.getMaxConcurrentPerSubject() == null ? d.maxConcurrentPerSubject() : Math.max(0, s.getMaxConcurrentPerSubject()),
                s.getMaxConcurrentPerApplication() == null
                        ? d.maxConcurrentPerApplication() : Math.max(0, s.getMaxConcurrentPerApplication()),
                s.getMaxConcurrentGlobal() == null ? d.maxConcurrentGlobal() : Math.max(0, s.getMaxConcurrentGlobal()),
                s.getUpstreamTimeoutSeconds() == null ? 0 : Math.max(0, s.getUpstreamTimeoutSeconds()));
    }

    private static long nonNegative(@Nullable Long value) {
        return value == null ? 0L : Math.max(0L, value);
    }

    private static BigDecimal orZero(@Nullable BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
