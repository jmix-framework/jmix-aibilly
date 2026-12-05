package io.jmix.aibilly.service.gateway;

import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.entity.ContentFilterAction;
import io.jmix.aibilly.entity.ContentFilterRule;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.FetchPlan;
import io.jmix.core.security.SystemAuthenticator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Assembles the content filter for one provider: nothing when the provider is unfiltered (a
 * local one without {@code contentFilterEnabled}); otherwise the built-in rules plus the active
 * {@link ContentFilterRule}s that are global or scoped to that provider. The response filter
 * (external providers with {@code responseFilterEnabled}) is the built-ins plus the rules marked
 * {@code applyToResponse}, all as redactions. A custom rule with an invalid pattern is skipped
 * with an ERROR log.
 */
@Component("aibilly_ContentFilterService")
public class ContentFilterService {

    private static final Logger log = LoggerFactory.getLogger(ContentFilterService.class);

    private final DataManager dataManager;
    private final AppSettings appSettings;
    private final SystemAuthenticator systemAuthenticator;

    public ContentFilterService(DataManager dataManager, AppSettings appSettings,
                                SystemAuthenticator systemAuthenticator) {
        this.dataManager = dataManager;
        this.appSettings = appSettings;
        this.systemAuthenticator = systemAuthenticator;
    }

    /**
     * @param upstream the provider a request goes to
     * @return the request filter (empty when the provider is unfiltered)
     */
    public ContentFilter requestFilter(UpstreamTarget upstream) {
        if (!upstream.requestFilter()) {
            return new ContentFilter(List.of());
        }
        return build(upstream, false);
    }

    /**
     * @param upstream the provider a response comes from
     * @return the response filter, or an empty one when response filtering is off
     */
    public ContentFilter responseFilter(UpstreamTarget upstream) {
        if (!upstream.responseFilter()) {
            return new ContentFilter(List.of());
        }
        return build(upstream, true);
    }

    private ContentFilter build(UpstreamTarget upstream, boolean response) {
        return systemAuthenticator.withSystem(() -> {
            String hosts = appSettings.load(BillingSettings.class).getInternalHostPatterns();
            List<ContentFilter.Rule> rules = new ArrayList<>(BuiltInContentRules.rules(hosts == null ? "" : hosts));
            List<ContentFilterRule> custom = dataManager.unconstrained().load(ContentFilterRule.class)
                    .query("select r from aibilly_ContentFilterRule r where r.active = true"
                            + " and (r.upstream is null or r.upstream.id = :upstream)")
                    .parameter("upstream", upstream.id())
                    .fetchPlan(FetchPlan.BASE)
                    .list();
            for (ContentFilterRule rule : custom) {
                if (response && !Boolean.TRUE.equals(rule.getApplyToResponse())) {
                    continue;
                }
                try {
                    rules.add(new ContentFilter.Rule(rule.getCode(), Pattern.compile(rule.getPattern()),
                            rule.getAction() != null ? rule.getAction() : ContentFilterAction.REDACT,
                            StringUtils.hasText(rule.getPlaceholder()) ? rule.getPlaceholder()
                                    : BuiltInContentRules.placeholder(rule.getCode()), null));
                } catch (PatternSyntaxException e) {
                    log.error("Content filter rule {} has an invalid pattern and is skipped", rule.getCode());
                }
            }
            // BLOCK rules are evaluated before any redaction regardless of order (see ContentFilter)
            return new ContentFilter(rules);
        });
    }
}
