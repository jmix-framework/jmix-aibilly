package io.jmix.aibilly.security.role;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.service.model.BillingDailyUsage;
import io.jmix.aibilly.service.model.BillingTokenUsage;
import io.jmix.security.model.EntityAttributePolicyAction;
import io.jmix.security.model.EntityPolicyAction;
import io.jmix.security.role.annotation.EntityAttributePolicy;
import io.jmix.security.role.annotation.EntityPolicy;
import io.jmix.security.role.annotation.ResourceRole;
import io.jmix.securityflowui.role.annotation.MenuPolicy;
import io.jmix.securityflowui.role.annotation.ViewPolicy;

/**
 * The personal API cabinet: the token view, the usage view, and reading one's own tokens.
 * <b>Opt-in</b> — assign it to users who may drive the gateway with personal tokens, either
 * through the identity provider / a role assignment (recorded as an {@code IDP} grant at
 * sign-in) or implicitly via an administrator's {@code ADMIN} grant (added to the session at
 * sign-in by {@code PersonalTokenGrantLoginListener}).
 * <p>
 * The role only opens the UI. Issuing and using a token are checked against the grants
 * themselves ({@code PersonalTokenAccessService}) — on issue, and on every proxy request — so a
 * withdrawn grant takes effect without waiting for the owner's session to end, and an
 * administrator's blanket {@code *} grant does not imply personal tokens.
 * <p>
 * <b>Read-only on {@code ApiToken}, with {@code username}, {@code tokenHash} and
 * {@code application} withheld.</b> Issuing and revoking run through {@code ApiTokenService},
 * owner-scoped on {@code UnconstrainedDataManager}, so no CREATE/UPDATE is granted.
 */
@ResourceRole(name = "AI billing: personal API tokens", code = PersonalApiTokenRole.CODE)
public interface PersonalApiTokenRole {

    String CODE = "personal-api-tokens";

    @ViewPolicy(viewIds = {"aibilly_ApiTokenListView", "aibilly_ApiUsageView"})
    @MenuPolicy(menuIds = {"aibilly_ApiTokenListView", "aibilly_ApiUsageView"})
    void cabinetScreens();

    /**
     * Reading the owner's token list. Display attributes only — never {@code username},
     * {@code tokenHash} or {@code application}.
     */
    @EntityPolicy(entityClass = ApiToken.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = ApiToken.class,
            attributes = {"id", "name", "tokenPrefix", "createdDate", "lastUsedAt", "expiresAt", "revoked", "revokedAt"},
            action = EntityAttributePolicyAction.VIEW)
    void personalTokensOwnRead();

    /**
     * The usage view's daily and per-token rows (in-memory DTOs, never stored).
     */
    @EntityPolicy(entityClass = BillingDailyUsage.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = BillingDailyUsage.class, attributes = "*",
            action = EntityAttributePolicyAction.VIEW)
    @EntityPolicy(entityClass = BillingTokenUsage.class, actions = EntityPolicyAction.READ)
    @EntityAttributePolicy(entityClass = BillingTokenUsage.class, attributes = "*",
            action = EntityAttributePolicyAction.VIEW)
    void usageReadModel();
}
