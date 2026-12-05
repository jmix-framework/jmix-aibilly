package io.jmix.aibilly.security;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.security.role.PersonalApiTokenRole;
import io.jmix.aibilly.service.PersonalTokenAccessService;
import io.jmix.security.role.RoleGrantedAuthorityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

/**
 * Applies personal-token grants at every successful interactive sign-in (the Jmix login view, form
 * login, OIDC/SAML login — anything that publishes {@link InteractiveAuthenticationSuccessEvent}),
 * independent of how users and roles are stored:
 * <ul>
 *     <li>If the signed-in user's authorities contain the resource role
 *     {@code jmix.aibilly.personal-token-role} (default {@code personal-api-tokens}) — assigned by
 *     an identity provider's claims or by a role assignment — the user's {@code IDP} grant is
 *     recorded (or kept); otherwise it is removed. The proxy has no session, so it checks this
 *     stored grant rather than the session's roles.</li>
 *     <li>If the role is absent but an administrator granted personal tokens in the application
 *     ({@code ADMIN} grant), the add-on's {@link PersonalApiTokenRole} is added to the current
 *     session's authentication so the cabinet views open.</li>
 * </ul>
 * A failure here never blocks the sign-in; it is logged and the user goes without the role.
 */
@Component("aibilly_PersonalTokenGrantLoginListener")
public class PersonalTokenGrantLoginListener {

    private static final Logger log = LoggerFactory.getLogger(PersonalTokenGrantLoginListener.class);

    private final PersonalTokenAccessService personalTokenAccessService;
    private final RoleGrantedAuthorityUtils roleGrantedAuthorityUtils;
    private final AibillyProperties properties;

    public PersonalTokenGrantLoginListener(PersonalTokenAccessService personalTokenAccessService,
                                           RoleGrantedAuthorityUtils roleGrantedAuthorityUtils,
                                           AibillyProperties properties) {
        this.personalTokenAccessService = personalTokenAccessService;
        this.roleGrantedAuthorityUtils = roleGrantedAuthorityUtils;
        this.properties = properties;
    }

    @EventListener
    public void onInteractiveAuthenticationSuccess(InteractiveAuthenticationSuccessEvent event) {
        Authentication authentication = event.getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return;
        }
        String username = usernameOf(authentication);
        GrantedAuthority role = roleGrantedAuthorityUtils.createResourceRoleGrantedAuthority(
                properties.getPersonalTokenRole());
        boolean assigned = authentication.getAuthorities().stream()
                .anyMatch(a -> role.getAuthority().equals(a.getAuthority()));
        try {
            personalTokenAccessService.recordIdentityProviderRole(username, assigned);
            if (!assigned && personalTokenAccessService.hasAdministratorGrant(username)) {
                addRoleToSession(authentication,
                        roleGrantedAuthorityUtils.createResourceRoleGrantedAuthority(PersonalApiTokenRole.CODE));
            }
        } catch (RuntimeException e) {
            log.warn("Could not apply personal API token grants of {}: {}", username, e.toString());
        }
    }

    /**
     * Replaces the session's authentication with a copy that also carries the role. Only done when
     * the current security context holds the very authentication the event reports (the context
     * object is the one stored in the HTTP session, so the change survives the request).
     */
    private void addRoleToSession(Authentication authentication, GrantedAuthority role) {
        SecurityContext context = SecurityContextHolder.getContext();
        if (context.getAuthentication() != authentication) {
            log.debug("Personal-token role not added: the security context holds another authentication");
            return;
        }
        Authentication extended = authentication.toBuilder()
                .authorities(authorities -> authorities.add(role))
                .build();
        context.setAuthentication(extended);
    }

    static String usernameOf(Authentication authentication) {
        Object principal = authentication.getPrincipal();
        return principal instanceof UserDetails userDetails ? userDetails.getUsername() : authentication.getName();
    }
}
