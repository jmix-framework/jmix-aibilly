package io.jmix.aibilly.security.role;

import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.ApiUsageRecord;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.entity.BillingModelPrice;
import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.entity.ContentFilterRule;
import io.jmix.aibilly.entity.ModelRoute;
import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.UpstreamAccess;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.aibilly.security.BillingAdministrationContext;
import io.jmix.aibilly.service.model.BillingDailyUsage;
import io.jmix.aibilly.service.model.BillingEndUserUsage;
import io.jmix.aibilly.service.model.BillingSubjectUsage;
import io.jmix.aibilly.service.model.BillingTokenUsage;
import io.jmix.security.model.EntityAttributePolicyAction;
import io.jmix.security.model.EntityPolicyAction;
import io.jmix.security.role.annotation.EntityAttributePolicy;
import io.jmix.security.role.annotation.EntityPolicy;
import io.jmix.security.role.annotation.ResourceRole;
import io.jmix.security.role.annotation.SpecificPolicy;
import io.jmix.securityflowui.role.annotation.MenuPolicy;
import io.jmix.securityflowui.role.annotation.ViewPolicy;

/**
 * Administration of the LLM gateway: usage of every subject, all tokens, personal-token grants,
 * prices, quotas, applications, upstream providers, routes, access rows and content filter rules
 * — every add-on view (except the personal cabinet, which is {@link PersonalApiTokenRole}'s) and
 * full access to every add-on entity, plus {@link BillingAdministrationContext}.
 * <p>
 * It does not include personal tokens for the administrator: those need a grant like everybody
 * else's.
 */
@ResourceRole(name = "AI billing: administrator", code = AibillyAdminRole.CODE)
public interface AibillyAdminRole {

    String CODE = "aibilly-admin";

    @ViewPolicy(viewIds = {
            "aibilly_BillingAdminView",
            "aibilly_BillingSettingsView",
            "aibilly_GatewayAdminView",
            "aibilly_ApiQuotaOverride.detail",
            "aibilly_BillingApplication.detail",
            "aibilly_BillingModelPrice.detail",
            "aibilly_UpstreamProvider.detail",
            "aibilly_ModelRoute.detail",
            "aibilly_UpstreamAccess.detail",
            "aibilly_ContentFilterRule.detail"
    })
    @MenuPolicy(menuIds = {"aibilly_BillingAdminView", "aibilly_BillingSettingsView", "aibilly_GatewayAdminView"})
    void screens();

    @SpecificPolicy(resources = BillingAdministrationContext.NAME)
    void administration();

    @EntityPolicy(entityClass = ApiToken.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = ApiToken.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void apiToken();

    @EntityPolicy(entityClass = ApiUsageRecord.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = ApiUsageRecord.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void apiUsageRecord();

    @EntityPolicy(entityClass = ApiQuotaOverride.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = ApiQuotaOverride.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void apiQuotaOverride();

    @EntityPolicy(entityClass = BillingApplication.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = BillingApplication.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void billingApplication();

    @EntityPolicy(entityClass = BillingModelPrice.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = BillingModelPrice.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void billingModelPrice();

    @EntityPolicy(entityClass = BillingSettings.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = BillingSettings.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void billingSettings();

    @EntityPolicy(entityClass = PersonalTokenGrant.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = PersonalTokenGrant.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void personalTokenGrant();

    @EntityPolicy(entityClass = UpstreamProvider.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = UpstreamProvider.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void upstreamProvider();

    @EntityPolicy(entityClass = ModelRoute.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = ModelRoute.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void modelRoute();

    @EntityPolicy(entityClass = UpstreamAccess.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = UpstreamAccess.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void upstreamAccess();

    @EntityPolicy(entityClass = ContentFilterRule.class, actions = EntityPolicyAction.ALL)
    @EntityAttributePolicy(entityClass = ContentFilterRule.class, attributes = "*", action = EntityAttributePolicyAction.MODIFY)
    void contentFilterRule();

    @EntityPolicy(entityClass = BillingSubjectUsage.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = BillingSubjectUsage.class, attributes = "*", action = EntityAttributePolicyAction.VIEW)
    @EntityPolicy(entityClass = BillingDailyUsage.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = BillingDailyUsage.class, attributes = "*", action = EntityAttributePolicyAction.VIEW)
    @EntityPolicy(entityClass = BillingTokenUsage.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = BillingTokenUsage.class, attributes = "*", action = EntityAttributePolicyAction.VIEW)
    @EntityPolicy(entityClass = BillingEndUserUsage.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = BillingEndUserUsage.class, attributes = "*", action = EntityAttributePolicyAction.VIEW)
    void reportReadModel();
}
