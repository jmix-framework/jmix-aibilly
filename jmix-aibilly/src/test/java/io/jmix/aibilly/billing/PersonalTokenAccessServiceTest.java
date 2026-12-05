package io.jmix.aibilly.billing;

import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.service.PersonalTokenAccessService;
import io.jmix.aibilly.test_support.RoleScopedAuthenticator;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.AccessDeniedException;
import io.jmix.core.security.SystemAuthenticator;
import io.jmix.core.security.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Who may use personal API tokens: nobody by default; an administrator's grant or the identity
 * provider's role (recorded at login) entitles a user, each source independent of the other;
 * only an administrator grants and withdraws, and only their own kind of grant.
 */
@SpringBootTest
@ActiveProfiles("test")
class PersonalTokenAccessServiceTest {

    private static final List<String> DEFAULT_ROLE = List.<String>of();

    @Autowired
    PersonalTokenAccessService service;
    @Autowired
    RoleScopedAuthenticator roleScopedAuthenticator;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    AppSettings appSettings;
    @Autowired
    UserRepository userRepository;

    BillingTestData data;
    String alice;
    String bob;

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings, userRepository);
        alice = "alice-" + UUID.randomUUID();
        bob = "bob-" + UUID.randomUUID();
        data.user(alice);
    }

    @AfterEach
    void tearDown() {
        data.cleanUp(alice, bob);
    }

    @Test
    void nobodyIsEntitledByDefault() {
        assertThat(service.isEntitled(alice)).isFalse();
        assertThat(service.isEntitled(null)).isFalse();
        assertThat(roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, service::currentUserEntitled)).isFalse();
    }

    @Test
    void theIdentityProviderRoleIsRecordedAndRemovedWithoutTouchingTheAdministratorsGrant() {
        service.recordIdentityProviderRole(alice, true);
        service.recordIdentityProviderRole(alice, true);
        assertThat(sources(alice)).containsExactly(PersonalTokenGrantSource.IDP);
        assertThat(service.isEntitled(alice)).isTrue();

        systemAuthenticator.runWithSystem(() -> service.grant(alice, "pilot"));
        service.recordIdentityProviderRole(alice, false);

        assertThat(sources(alice)).containsExactly(PersonalTokenGrantSource.ADMIN);
        assertThat(service.isEntitled(alice)).isTrue();
        assertThat(service.hasAdministratorGrant(alice)).isTrue();
    }

    @Test
    void onlyAnAdministratorGrantsWithdrawsAndLists() {
        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, () -> service.grant(alice, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, service::loadForAdministration))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(service.isEntitled(alice)).isFalse();

        PersonalTokenGrant grant = systemAuthenticator.withSystem(() -> service.grant(alice, "  pilot  "));
        assertThat(grant.getNote()).isEqualTo("pilot");
        assertThat(service.isEntitled(alice)).isTrue();

        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, () -> {
            service.withdraw(grant.getId());
            return null;
        })).isInstanceOf(AccessDeniedException.class);

        systemAuthenticator.runWithSystem(() -> service.withdraw(grant.getId()));
        assertThat(service.isEntitled(alice)).isFalse();
    }

    @Test
    void grantingIsIdempotentAndNeedsAKnownUser() {
        systemAuthenticator.runWithSystem(() -> {
            service.grant(alice, "first");
            service.grant(alice, null);
        });
        assertThat(sources(alice)).containsExactly(PersonalTokenGrantSource.ADMIN);

        assertThatThrownBy(() -> systemAuthenticator.withSystem(() -> service.grant(bob, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.isEntitled(bob)).isFalse();
    }

    @Test
    void anIdentityProviderGrantIsNotWithdrawnHere() {
        service.recordIdentityProviderRole(alice, true);
        PersonalTokenGrant idp = grants(alice).get(0);

        assertThatThrownBy(() -> systemAuthenticator.runWithSystem(() -> service.withdraw(idp.getId())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.isEntitled(alice)).isTrue();
    }

    @Test
    void grantCandidatesAreKnownUsersWithoutAnAdministratorGrant() {
        assertThat(systemAuthenticator.withSystem(service::loadGrantCandidates))
                .extracting(u -> u.username()).contains(alice);

        systemAuthenticator.runWithSystem(() -> service.grant(alice, null));

        assertThat(systemAuthenticator.withSystem(service::loadGrantCandidates))
                .extracting(u -> u.username()).doesNotContain(alice);
    }

    private List<PersonalTokenGrant> grants(String username) {
        return systemAuthenticator.withSystem(() -> dataManager.load(PersonalTokenGrant.class)
                .query("select g from aibilly_PersonalTokenGrant g where g.username = :u").parameter("u", username)
                .list());
    }

    private List<PersonalTokenGrantSource> sources(String username) {
        return grants(username).stream().map(PersonalTokenGrant::getSource).toList();
    }
}
