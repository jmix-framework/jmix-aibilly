package io.jmix.aibilly.security;

import io.jmix.core.accesscontext.SpecificOperationAccessContext;

/**
 * Specific access context gating the cross-subject billing operations: reading every subject's
 * API usage, issuing and revoking application tokens, revoking another user's token, and granting
 * or withdrawing personal-token grants. Granted by {@code AibillyAdminRole} (and by any role with a
 * blanket {@code *} specific policy); checked in the services, so a hidden screen is only
 * degradation.
 */
public class BillingAdministrationContext extends SpecificOperationAccessContext {

    public static final String NAME = "aibilly.administration";

    public BillingAdministrationContext() {
        super(NAME);
    }
}
