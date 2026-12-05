package io.jmix.aibilly.billing;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.security.role.PersonalApiTokenRole;
import io.jmix.aibilly.service.ApiTokenCodec;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.aibilly.service.BillingMonthSummary;
import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.aibilly.service.BillingQuotaService;
import io.jmix.aibilly.service.BillingReportService;
import io.jmix.aibilly.service.IssuedApiToken;
import io.jmix.aibilly.service.model.BillingEndUserUsage;
import io.jmix.aibilly.service.model.BillingSubjectType;
import io.jmix.aibilly.service.model.BillingSubjectUsage;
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
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Billing applications as subjects: admin-only application tokens, deactivation, the
 * application quota, per-model prices in the cost, and the subject report.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationBillingTest {

    private static final List<String> DEFAULT_ROLE = List.<String>of();
    private static final BillingPeriod MARCH = BillingPeriod.of(YearMonth.of(2026, 3));

    @Autowired
    ApiTokenService apiTokenService;
    @Autowired
    BillingQuotaService quotaService;
    @Autowired
    BillingReportService reportService;
    @Autowired
    RoleScopedAuthenticator roleScopedAuthenticator;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    AppSettings appSettings;

    BillingTestData data;
    BillingApplication app;
    String alice;

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings);
        app = data.application("crm-" + UUID.randomUUID().toString().substring(0, 8), null, null);
        alice = "alice-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        data.cleanUp(alice);
        data.cleanUpApplications(app);
    }

    private IssuedApiToken issueAsAdmin() {
        return systemAuthenticator.withSystem(() -> apiTokenService.issueForApplication(app.getId(), "prod", null));
    }

    @Test
    void administratorIssuesAnApplicationTokenThatAuthenticatesAsTheApplication() {
        IssuedApiToken issued = issueAsAdmin();

        assertThat(issued.plainToken()).startsWith(ApiTokenCodec.APPLICATION_SCHEME_PREFIX);
        assertThat(issued.token().getTokenPrefix()).hasSize(16).startsWith("jai_app_");
        ApiTokenIdentity identity = apiTokenService.authenticate(issued.plainToken()).orElseThrow();
        assertThat(identity.isApplication()).isTrue();
        assertThat(identity.applicationId()).isEqualTo(app.getId());
        assertThat(identity.username()).isNull();
        ApiToken stored = systemAuthenticator.withSystem(() -> dataManager.load(ApiToken.class).id(issued.token().getId()).one());
        assertThat(stored.getTokenHash()).isEqualTo(ApiTokenCodec.hash(issued.plainToken()));
    }

    @Test
    void deactivatingTheApplicationRejectsItsTokens() {
        IssuedApiToken issued = issueAsAdmin();
        data.setActive(app, false);

        assertThat(apiTokenService.authenticate(issued.plainToken())).isEmpty();

        data.setActive(app, true);
        assertThat(apiTokenService.authenticate(issued.plainToken())).isPresent();
    }

    @Test
    void aUserCanNeitherIssueNorSeeApplicationTokens() {
        IssuedApiToken appToken = issueAsAdmin();

        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE,
                () -> apiTokenService.issueForApplication(app.getId(), "mine", null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE,
                () -> apiTokenService.loadForApplication(app.getId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE, () -> {
            apiTokenService.revoke(appToken.token().getId());
            return null;
        })).isInstanceOf(IllegalArgumentException.class);

        data.grant(alice, PersonalTokenGrantSource.ADMIN);
        List<String> withPersonalTokens = List.of(PersonalApiTokenRole.CODE);
        roleScopedAuthenticator.callAs(alice, withPersonalTokens, () -> apiTokenService.issue("own", null));
        List<ApiToken> visible = roleScopedAuthenticator.callAs(alice, withPersonalTokens, apiTokenService::loadForCurrentUser);
        assertThat(visible).extracting(ApiToken::getName).containsExactly("own");
    }

    @Test
    void applicationQuotaUsesItsOwnValueElseTheApplicationDefault() {
        IssuedApiToken issued = issueAsAdmin();
        ApiTokenIdentity identity = apiTokenService.authenticate(issued.plainToken()).orElseThrow();
        data.settings("0", "0", 999);   // the user default must not apply to applications
        assertThat(quotaService.currentStatus(identity).limited()).isFalse();

        systemAuthenticator.runWithSystem(() -> {
            var settings = appSettings.load(io.jmix.aibilly.entity.BillingSettings.class);
            settings.setDefaultApplicationMonthlyTokenQuota(50L);
            appSettings.save(settings);
        });
        assertThat(quotaService.currentStatus(identity).quota()).isEqualTo(50);

        systemAuthenticator.runWithSystem(() -> {
            BillingApplication loaded = dataManager.load(BillingApplication.class).id(app.getId()).one();
            loaded.setMonthlyTokenQuota(100L);
            dataManager.save(loaded);
        });
        data.applicationUsage(app, issued.token(), OffsetDateTime.now(ZoneOffset.UTC), "m", 70, 30);
        assertThat(quotaService.currentStatus(identity).quota()).isEqualTo(100);
        assertThat(quotaService.currentStatus(identity).exhausted()).isTrue();
    }

    @Test
    void perModelPricesAreUsedInTheCost() {
        data.settings("1.00", "1.00", 0);
        data.modelPrice("big-model", "10.00", "30.00");
        ApiToken token = data.token(alice, "t", BillingTestData.newPlainToken());
        OffsetDateTime at = OffsetDateTime.of(2026, 3, 10, 12, 0, 0, 0, ZoneOffset.UTC);
        data.usage(token, at, 1_000_000, 0);                    // model "m": default 1.00
        systemAuthenticator.runWithSystem(() -> {
            var row = dataManager.create(io.jmix.aibilly.entity.ApiUsageRecord.class);
            row.setToken(token);
            row.setUsername(alice);
            row.setRequestedAt(at);
            row.setEndpoint("/v1/chat/completions");
            row.setModel("big-model");
            row.setPromptTokens(100_000L);                      // 10.00 * 0.1 = 1.00
            row.setCompletionTokens(100_000L);                  // 30.00 * 0.1 = 3.00
            row.setStatusCode(200);
            dataManager.save(row);
        });

        BillingMonthSummary summary = roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE,
                () -> reportService.summaryForCurrentUser(MARCH));

        assertThat(summary.cost()).isEqualByComparingTo("5.00");
    }

    @Test
    void subjectReportListsApplicationsAndFilters() {
        IssuedApiToken issued = issueAsAdmin();
        OffsetDateTime at = OffsetDateTime.of(2026, 3, 5, 9, 0, 0, 0, ZoneOffset.UTC);
        data.applicationUsage(app, issued.token(), at, "m", 400, 100);
        ApiToken userToken = data.token(alice, "t", BillingTestData.newPlainToken());
        data.usage(userToken, at, 1, 1);

        List<BillingSubjectUsage> apps = systemAuthenticator.withSystem(
                () -> reportService.subjectsForAdministration(MARCH, BillingSubjectType.APPLICATION, app.getCode()));
        assertThat(apps).singleElement().satisfies(u -> {
            assertThat(u.getSubject()).isEqualTo(app.getName());
            assertThat(u.getTotalTokens()).isEqualTo(500);
        });
        List<BillingSubjectUsage> all = systemAuthenticator.withSystem(
                () -> reportService.subjectsForAdministration(MARCH, null, null));
        assertThat(all).extracting(BillingSubjectUsage::getSubjectCode).contains(app.getCode(), alice);
        // a user's cabinet never shows application usage
        BillingMonthSummary own = roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE,
                () -> reportService.summaryForCurrentUser(MARCH));
        assertThat(own.totalTokens()).isEqualTo(2);
    }

    @Test
    void applicationUsageIsBrokenDownByEndUserForAdministratorsOnly() {
        IssuedApiToken issued = issueAsAdmin();
        OffsetDateTime at = OffsetDateTime.of(2026, 3, 7, 9, 0, 0, 0, ZoneOffset.UTC);
        data.applicationUsage(app, issued.token(), at, "m", 100, 50, "alice@example.com");
        data.applicationUsage(app, issued.token(), at.plusHours(1), "m", 300, 100, "alice@example.com");
        data.applicationUsage(app, issued.token(), at, "m", 10, 10, "bob@example.com");
        data.applicationUsage(app, issued.token(), at, "m", 1000, 0, null);
        data.applicationUsage(app, issued.token(), at.plusMonths(1), "m", 5, 5, "bob@example.com"); // April

        List<BillingEndUserUsage> rows = systemAuthenticator.withSystem(
                () -> reportService.endUsersForAdministration(MARCH, app.getId()));

        assertThat(rows).extracting(BillingEndUserUsage::getEndUser)
                .containsExactly(null, "alice@example.com", "bob@example.com");
        assertThat(rows).extracting(BillingEndUserUsage::getTotalTokens).containsExactly(1000L, 550L, 20L);
        assertThat(rows.get(1).getRequests()).isEqualTo(2);
        assertThat(rows.get(1).getCost()).isNotNull();

        BillingSubjectUsage subject = systemAuthenticator.withSystem(
                () -> reportService.subjectsForAdministration(MARCH, BillingSubjectType.APPLICATION, app.getCode()))
                .getFirst();
        assertThat(subject.getApplicationId()).isEqualTo(app.getId());
        assertThat(subject.getTotalTokens()).isEqualTo(1570L);

        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, DEFAULT_ROLE,
                () -> reportService.endUsersForAdministration(MARCH, app.getId())))
                .isInstanceOf(AccessDeniedException.class);
    }
}
