package io.jmix.aibilly.security;

import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.security.role.PersonalApiTokenRole;
import io.jmix.aibilly.service.PersonalTokenAccessService;
import io.jmix.core.DataManager;
import io.jmix.core.security.SystemAuthenticator;
import io.jmix.core.security.UserRepository;
import io.jmix.core.security.InMemoryUserRepository;
import io.jmix.security.role.RoleGrantedAuthorityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The generic sign-in listener: the personal-token role among the authorities records the IDP
 * grant, its absence removes it; an administrator's grant adds the role to the session.
 */
@SpringBootTest
class PersonalTokenGrantLoginListenerTest {

    @Autowired
    ApplicationEventPublisher eventPublisher;
    @Autowired
    PersonalTokenAccessService accessService;
    @Autowired
    RoleGrantedAuthorityUtils roleGrantedAuthorityUtils;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    UserRepository userRepository;

    String alice;

    @BeforeEach
    void setUp() {
        alice = "alice-" + UUID.randomUUID();
        ((InMemoryUserRepository) userRepository).addUser(User.withUsername(alice).password("{noop}x").build());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        systemAuthenticator.runWithSystem(() -> dataManager.remove(grants().toArray()));
    }

    @Test
    void theRoleRecordsTheGrantAndItsAbsenceRemovesIt() {
        signIn(List.of(role()));
        assertThat(sources()).containsExactly(PersonalTokenGrantSource.IDP);
        assertThat(accessService.isEntitled(alice)).isTrue();

        signIn(List.of());
        assertThat(sources()).isEmpty();
        assertThat(accessService.isEntitled(alice)).isFalse();
    }

    @Test
    void anAdministratorsGrantAddsTheRoleToTheSession() {
        systemAuthenticator.runWithSystem(() -> accessService.grant(alice, "pilot"));

        Authentication session = signIn(List.of());

        assertThat(session.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains(role().getAuthority());
        assertThat(sources()).containsExactly(PersonalTokenGrantSource.ADMIN);
    }

    private GrantedAuthority role() {
        return roleGrantedAuthorityUtils.createResourceRoleGrantedAuthority(PersonalApiTokenRole.CODE);
    }

    private Authentication signIn(List<GrantedAuthority> authorities) {
        UserDetails user = User.withUsername(alice).password("").authorities(authorities).build();
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, authorities);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        eventPublisher.publishEvent(new InteractiveAuthenticationSuccessEvent(authentication, getClass()));
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private List<PersonalTokenGrant> grants() {
        return systemAuthenticator.withSystem(() -> dataManager.load(PersonalTokenGrant.class)
                .query("select g from aibilly_PersonalTokenGrant g where g.username = :u").parameter("u", alice)
                .list());
    }

    private List<PersonalTokenGrantSource> sources() {
        return grants().stream().map(PersonalTokenGrant::getSource).toList();
    }
}
