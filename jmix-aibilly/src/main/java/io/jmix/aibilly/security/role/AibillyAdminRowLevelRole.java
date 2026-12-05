package io.jmix.aibilly.security.role;

import io.jmix.security.role.annotation.RowLevelRole;

/**
 * Empty row-level companion for {@link AibillyAdminRole}, for identity providers that put the
 * code into token claims (see {@link PersonalApiTokenRowLevelRole}). Grants nothing.
 */
@RowLevelRole(name = "AI billing: administrator (row-level stub)", code = AibillyAdminRole.CODE)
public interface AibillyAdminRowLevelRole {
}
