package io.jmix.aibilly.billing;

import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.service.BillingUserDataService;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.SystemAuthenticator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Deleting a user's gateway data removes their usage, tokens, quota override and grants, and
 * leaves every other user's data alone.
 */
@SpringBootTest
@ActiveProfiles("test")
class BillingUserDataServiceTest {

    @Autowired
    BillingUserDataService service;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    AppSettings appSettings;

    BillingTestData data;
    String alice;
    String bob;

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings);
        alice = "alice-" + UUID.randomUUID();
        bob = "bob-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        data.cleanUp(alice, bob);
    }

    @Test
    void removesOnlyTheGivenUsersData() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ApiToken aliceToken = data.token(alice, "laptop", BillingTestData.newPlainToken());
        data.usage(aliceToken, now, 10, 5);
        data.quotaOverride(alice, 1000);
        ApiToken bobToken = data.token(bob, "laptop", BillingTestData.newPlainToken());
        data.usage(bobToken, now, 7, 3);

        systemAuthenticator.runWithSystem(() -> service.deleteDataOwnedBy(alice));

        assertThat(data.usageOf(alice)).isEmpty();
        assertThat(count(ApiToken.class, "aibilly_ApiToken", alice)).isZero();
        assertThat(count(ApiQuotaOverride.class, "aibilly_ApiQuotaOverride", alice)).isZero();
        assertThat(count(PersonalTokenGrant.class, "aibilly_PersonalTokenGrant", alice)).isZero();

        assertThat(data.usageOf(bob)).hasSize(1);
        assertThat(count(ApiToken.class, "aibilly_ApiToken", bob)).isEqualTo(1);
        assertThat(count(PersonalTokenGrant.class, "aibilly_PersonalTokenGrant", bob)).isEqualTo(1);
    }

    private long count(Class<?> entityClass, String entityName, String username) {
        return systemAuthenticator.withSystem(() -> dataManager.loadValue(
                        "select count(e) from " + entityName + " e where e.username = :u", Long.class)
                .parameter("u", username)
                .one());
    }
}
