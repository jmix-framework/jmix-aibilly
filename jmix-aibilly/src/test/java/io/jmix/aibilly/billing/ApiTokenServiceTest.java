package io.jmix.aibilly.billing;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.security.role.PersonalApiTokenRole;
import io.jmix.aibilly.service.ApiTokenCodec;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.aibilly.service.IssuedApiToken;
import io.jmix.aibilly.test_support.RoleScopedAuthenticator;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.AccessDeniedException;
import io.jmix.core.security.SystemAuthenticator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issuing, listing, revoking and authenticating personal API tokens, run as ordinary chat users
 * (the IdP default role) so the owner-scoping and the withheld attributes are really exercised.
 * Personal tokens are opt-in: alice and bob hold a grant, carol does not.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApiTokenServiceTest {

    /**
     * A chat user who also holds the opt-in role (the token screen and reading own tokens); the
     * grant itself is what issuing and using check.
     */
    private static final List<String> DEFAULT_ROLE = List.of(PersonalApiTokenRole.CODE);

    @Autowired
    ApiTokenService apiTokenService;
    @Autowired
    RoleScopedAuthenticator roleScopedAuthenticator;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    AppSettings appSettings;

    BillingTestData data;
    String alice;
    String bob;
    String carol;

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings);
        alice = "alice-" + UUID.randomUUID();
        bob = "bob-" + UUID.randomUUID();
        carol = "carol-" + UUID.randomUUID();
        data.grant(alice, PersonalTokenGrantSource.ADMIN);
        data.grant(bob, PersonalTokenGrantSource.IDP);
    }

    @AfterEach
    void tearDown() {
        data.cleanUp(alice, bob, carol);
    }

    private IssuedApiToken issueAs(String user, String name, OffsetDateTime expiresAt) {
        return roleScopedAuthenticator.callAs(user, DEFAULT_ROLE, () -> apiTokenService.issue(name, expiresAt));
    }

    @Test
    void issueStoresOnlyTheHashAndReturnsThePlainTokenOnce() {
        IssuedApiToken issued = issueAs(alice, "  Laptop  ", null);

        assertThat(issued.plainToken()).startsWith(ApiTokenCodec.SCHEME_PREFIX);
        ApiToken stored = systemAuthenticator.withSystem(() ->
                dataManager.load(ApiToken.class).id(issued.token().getId()).one());
        assertThat(stored.getUsername()).isEqualTo(alice);
        assertThat(stored.getName()).isEqualTo("Laptop");
        assertThat(stored.getTokenHash()).isEqualTo(ApiTokenCodec.hash(issued.plainToken()))
                .isNotEqualTo(issued.plainToken());
        assertThat(stored.getTokenPrefix()).isEqualTo(issued.plainToken().substring(0, 12));
        assertThat(stored.getRevoked()).isFalse();
        assertThat(stored.getCreatedDate()).isNotNull();
    }

    @Test
    void authenticateResolvesAValidTokenToItsOwner() {
        IssuedApiToken issued = issueAs(alice, "cli", null);

        Optional<ApiTokenIdentity> identity = apiTokenService.authenticate(issued.plainToken());

        assertThat(identity).isPresent();
        assertThat(identity.get().username()).isEqualTo(alice);
        assertThat(identity.get().tokenId()).isEqualTo(issued.token().getId());
    }

    @Test
    void authenticateRejectsUnknownRevokedAndExpiredTokens() {
        assertThat(apiTokenService.authenticate(BillingTestData.newPlainToken())).isEmpty();
        assertThat(apiTokenService.authenticate("not-a-token")).isEmpty();

        IssuedApiToken revoked = issueAs(alice, "old", null);
        roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, () -> {
            apiTokenService.revoke(revoked.token().getId());
            return null;
        });
        assertThat(apiTokenService.authenticate(revoked.plainToken())).isEmpty();

        IssuedApiToken expiring = issueAs(alice, "short", OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5));
        systemAuthenticator.runWithSystem(() -> {
            ApiToken token = dataManager.load(ApiToken.class).id(expiring.token().getId()).one();
            token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1));
            dataManager.save(token);
        });
        assertThat(apiTokenService.authenticate(expiring.plainToken())).isEmpty();
    }

    @Test
    void ownersSeeOnlyTheirOwnTokens() {
        issueAs(alice, "alice-1", null);
        issueAs(alice, "alice-2", null);
        issueAs(bob, "bob-1", null);

        List<ApiToken> alices = roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, apiTokenService::loadForCurrentUser);

        assertThat(alices).extracting(ApiToken::getName).containsExactlyInAnyOrder("alice-1", "alice-2");
        // the chat role reads the list without the withheld owner key or hash being populated
        assertThat(alices).allSatisfy(t -> assertThat(t.getTokenPrefix()).isNotBlank());
    }

    @Test
    void aUserCannotRevokeSomeoneElsesToken() {
        IssuedApiToken bobs = issueAs(bob, "bob-1", null);

        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, () -> {
            apiTokenService.revoke(bobs.token().getId());
            return null;
        })).isInstanceOf(IllegalArgumentException.class);
        assertThat(apiTokenService.authenticate(bobs.plainToken())).isPresent();
    }

    @Test
    void onlyAnAdministratorRevokesAnyToken() {
        IssuedApiToken bobs = issueAs(bob, "bob-1", null);

        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, () -> {
            apiTokenService.revokeAsAdministrator(bobs.token().getId());
            return null;
        })).isInstanceOf(AccessDeniedException.class);

        systemAuthenticator.runWithSystem(() -> apiTokenService.revokeAsAdministrator(bobs.token().getId()));
        assertThat(apiTokenService.authenticate(bobs.plainToken())).isEmpty();
    }

    @Test
    void issueValidatesNameAndExpiry() {
        assertThatThrownBy(() -> issueAs(alice, "   ", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issueAs(alice, "x".repeat(101), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issueAs(alice, "past", OffsetDateTime.now(ZoneOffset.UTC).minusDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void markUsedStampsLastUsedAt() {
        IssuedApiToken issued = issueAs(alice, "cli", null);
        ApiTokenIdentity identity = apiTokenService.authenticate(issued.plainToken()).orElseThrow();

        systemAuthenticator.runWithSystem(() -> apiTokenService.markUsed(identity));

        ApiToken stored = systemAuthenticator.withSystem(() ->
                dataManager.load(ApiToken.class).id(issued.token().getId()).one());
        assertThat(stored.getLastUsedAt()).isNotNull();
    }

    @Test
    void issueIsDeniedWithoutAGrantEvenWithTheRoleInTheSession() {
        assertThatThrownBy(() -> issueAs(carol, "cli", null)).isInstanceOf(AccessDeniedException.class);

        long carols = systemAuthenticator.withSystem(() -> dataManager.loadValue(
                        "select count(t) from aibilly_ApiToken t where t.username = :u", Long.class)
                .parameter("u", carol).one());
        assertThat(carols).isZero();
    }

    @Test
    void aTokenStopsWhenItsOwnersLastGrantIsGoneAndWorksAgainWhenGranted() {
        IssuedApiToken issued = issueAs(alice, "cli", null);
        assertThat(apiTokenService.authenticate(issued.plainToken())).isPresent();

        data.ungrant(alice);
        assertThat(apiTokenService.authenticate(issued.plainToken())).isEmpty();

        data.grant(alice, PersonalTokenGrantSource.IDP);
        assertThat(apiTokenService.authenticate(issued.plainToken())).isPresent();
    }
}
