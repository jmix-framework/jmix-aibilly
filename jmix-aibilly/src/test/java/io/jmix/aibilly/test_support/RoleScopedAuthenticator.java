package io.jmix.aibilly.test_support;

import io.jmix.core.Metadata;
import io.jmix.security.role.RoleGrantedAuthorityUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * Test support for running a block of code as a synthetic non-{@code system} user
 * that carries specific resource roles, so Jmix security constraints (entity,
 * attribute, row-level) are actually enforced during the block.
 * <p>
 * This app is SSO-only and does not persist role assignments
 * ({@code setSynchronizeRoleAssignments(false)}), so {@code SystemAuthenticator.withUser}
 * (which resolves a user and its roles from the repository) cannot grant a role in a
 * test. Instead this builds a {@link User} principal whose authorities are the
 * requested resource roles — exactly how the OIDC mapper grants roles at login — and
 * installs it on the {@link SecurityContextHolder} for the block, restoring the
 * previous context afterwards. Pair it with {@code AuthenticatedAsSystem} for the
 * data setup/cleanup around the block.
 */
@Component
public class RoleScopedAuthenticator {

    private final RoleGrantedAuthorityUtils roleGrantedAuthorityUtils;
    private final Metadata metadata;

    public RoleScopedAuthenticator(RoleGrantedAuthorityUtils roleGrantedAuthorityUtils, Metadata metadata) {
        this.roleGrantedAuthorityUtils = roleGrantedAuthorityUtils;
        this.metadata = metadata;
    }

    /**
     * Runs {@code block} authenticated as {@code username} holding {@code roleCodes},
     * then restores the previous security context.
     *
     * @param username  the owner username the principal reports (what row-level and
     *                  ownership checks see)
     * @param roleCodes the resource-role codes to grant for the block
     * @param block     the code to run under that authentication
     * @param <T>       the block's result type
     * @return the block's result
     */
    public <T> T callAs(String username, Collection<String> roleCodes, Supplier<T> block) {
        List<GrantedAuthority> authorities = roleCodes.stream()
                .map(roleGrantedAuthorityUtils::createResourceRoleGrantedAuthority)
                .toList();

        UserDetails user = User.withUsername(username).password("").authorities(authorities).build();

        Authentication authentication = new UsernamePasswordAuthenticationToken(user, null, authorities);

        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            return block.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    /**
     * Void form of {@link #callAs(String, Collection, Supplier)}.
     *
     * @param username  the owner username the principal reports
     * @param roleCodes the resource-role codes to grant for the block
     * @param block     the code to run under that authentication
     */
    public void runAs(String username, Collection<String> roleCodes, Runnable block) {
        callAs(username, roleCodes, () -> {
            block.run();
            return null;
        });
    }
}
