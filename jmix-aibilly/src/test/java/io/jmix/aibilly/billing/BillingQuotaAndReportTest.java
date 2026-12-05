package io.jmix.aibilly.billing;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.service.BillingMonthSummary;
import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.aibilly.service.BillingQuotaService;
import io.jmix.aibilly.service.BillingReportService;
import io.jmix.aibilly.service.QuotaStatus;
import io.jmix.aibilly.service.model.BillingDailyUsage;
import io.jmix.aibilly.service.model.BillingTokenUsage;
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
 * The monthly quota (default from the runtime settings, per-user override, 0 = unlimited, the
 * UTC month boundary) and the cabinet/admin read side over seeded usage rows.
 */
@SpringBootTest
@ActiveProfiles("test")
class BillingQuotaAndReportTest {

    private static final YearMonth MONTH = YearMonth.of(2026, 3);
    private static final BillingPeriod PERIOD = BillingPeriod.of(MONTH);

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

    private static OffsetDateTime at(int month, int day, int hour) {
        return OffsetDateTime.of(2026, month, day, hour, 0, 0, 0, ZoneOffset.UTC);
    }

    @Test
    void usageCountsOnlyTheUtcCalendarMonth() {
        ApiToken token = data.token(alice, "t", BillingTestData.newPlainToken());
        data.usage(token, at(2, 28, 23), 1000, 1000);            // previous month
        data.usage(token, OffsetDateTime.of(2026, 3, 1, 1, 0, 0, 0, ZoneOffset.ofHours(4)), 7, 7); // = Feb 28 21:00 UTC
        data.usage(token, at(3, 1, 0), 100, 50);                 // first instant of March
        data.usage(token, at(3, 31, 23), 10, 5);
        data.usage(token, at(4, 1, 0), 9999, 9999);              // next month

        assertThat(quotaService.usedTokens(alice, PERIOD)).isEqualTo(165);
    }

    @Test
    void quotaComesFromTheSettingsUnlessOverridden() {
        assertThat(quotaService.effectiveQuota(alice)).isZero(); // default: unlimited

        data.settings("0", "0", 500);
        assertThat(quotaService.effectiveQuota(alice)).isEqualTo(500);

        data.quotaOverride(alice, 2000);
        assertThat(quotaService.effectiveQuota(alice)).isEqualTo(2000);
        assertThat(quotaService.effectiveQuota(bob)).isEqualTo(500);
    }

    @Test
    void quotaIsExhaustedOnceTheMonthReachesIt() {
        ApiToken token = data.token(alice, "t", BillingTestData.newPlainToken());
        data.quotaOverride(alice, 300);
        data.usage(token, at(3, 2, 10), 200, 99);

        QuotaStatus below = quotaService.status(alice, PERIOD);
        assertThat(below.exhausted()).isFalse();
        assertThat(below.remaining()).isEqualTo(1);

        data.usage(token, at(3, 2, 11), 1, 0);
        assertThat(quotaService.status(alice, PERIOD).exhausted()).isTrue();
    }

    @Test
    void cabinetShowsTheViewersOwnMonthOnly() {
        data.settings("1.00", "2.00", 0);
        ApiToken laptop = data.token(alice, "laptop", BillingTestData.newPlainToken());
        ApiToken ci = data.token(alice, "ci", BillingTestData.newPlainToken());
        ApiToken bobs = data.token(bob, "bob", BillingTestData.newPlainToken());
        data.usage(laptop, at(3, 3, 9), 1_000_000, 500_000);
        data.usage(laptop, at(3, 3, 18), 10, 10);
        data.usage(ci, at(3, 5, 9), 100, 0);
        data.usage(bobs, at(3, 3, 9), 7_777, 7_777);

        List<String> role = List.<String>of();
        BillingMonthSummary summary = roleScopedAuthenticator.callAs(alice, role,
                () -> reportService.summaryForCurrentUser(PERIOD));
        assertThat(summary.requests()).isEqualTo(3);
        assertThat(summary.promptTokens()).isEqualTo(1_000_110);
        assertThat(summary.completionTokens()).isEqualTo(500_010);
        assertThat(summary.cost()).isEqualByComparingTo("2.0001"); // 1.00011 + 1.00002
        assertThat(summary.currency()).isEqualTo("EUR");
        assertThat(summary.limited()).isFalse();

        List<BillingDailyUsage> daily = roleScopedAuthenticator.callAs(alice, role,
                () -> reportService.dailyForCurrentUser(PERIOD));
        assertThat(daily).hasSize(31);
        assertThat(daily.get(2).getLabel()).isEqualTo("03-03");
        assertThat(daily.get(2).getPromptTokens()).isEqualTo(1_000_010);
        assertThat(daily.get(4).getPromptTokens()).isEqualTo(100);
        assertThat(daily.get(0).getPromptTokens()).isZero();

        List<BillingTokenUsage> tokens = roleScopedAuthenticator.callAs(alice, role,
                () -> reportService.tokensForCurrentUser(PERIOD));
        assertThat(tokens).extracting(BillingTokenUsage::getTokenName).containsExactly("laptop", "ci");
        assertThat(tokens.get(0).getRequests()).isEqualTo(2);
    }

    @Test
    void crossUserReportIsForAdministratorsOnly() {
        ApiToken alices = data.token(alice, "a", BillingTestData.newPlainToken());
        data.usage(alices, at(3, 3, 9), 10, 20);
        data.quotaOverride(bob, 1234);

        assertThatThrownBy(() -> roleScopedAuthenticator.callAs(alice, List.<String>of(),
                () -> reportService.subjectsForAdministration(PERIOD, null, null))).isInstanceOf(AccessDeniedException.class);

        List<BillingSubjectUsage> users = systemAuthenticator.withSystem(
                () -> reportService.subjectsForAdministration(PERIOD, BillingSubjectType.USER, null));
        assertThat(users).filteredOn(u -> u.getSubject().equals(alice))
                .singleElement().satisfies(u -> assertThat(u.getTotalTokens()).isEqualTo(30));
        assertThat(users).filteredOn(u -> u.getSubject().equals(bob))
                .singleElement().satisfies(u -> {
                    assertThat(u.getTotalTokens()).isZero();
                    assertThat(u.getQuota()).isEqualTo(1234);
                });
    }
}
