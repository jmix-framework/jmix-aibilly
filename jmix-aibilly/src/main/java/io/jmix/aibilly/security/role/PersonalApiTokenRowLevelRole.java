package io.jmix.aibilly.security.role;

import io.jmix.security.role.annotation.RowLevelRole;

/**
 * Empty row-level companion for {@link PersonalApiTokenRole}. When an identity provider assigns
 * {@code personal-api-tokens} through token claims, Jmix's claims-to-roles mappers look the code
 * up in the row-level registry too and log "Row-level role ... not found" on every such sign-in
 * without a match. Grants nothing.
 */
@RowLevelRole(name = "AI billing: personal API tokens (row-level stub)", code = PersonalApiTokenRole.CODE)
public interface PersonalApiTokenRowLevelRole {
}
