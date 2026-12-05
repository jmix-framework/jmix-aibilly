package io.jmix.aibilly.billing;

import io.jmix.aibilly.AibillyTestConfiguration;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.service.model.BillingDailyUsage;
import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.view.api.ApiTokenListView;
import io.jmix.aibilly.view.api.ApiUsageView;
import io.jmix.aibilly.view.billing.BillingAdminView;
import io.jmix.aibilly.view.billing.BillingSettingsView;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.CurrentAuthentication;
import io.jmix.core.security.SystemAuthenticator;
import io.jmix.flowui.ViewNavigators;
import io.jmix.flowui.model.CollectionContainer;
import io.jmix.flowui.model.InstanceContainer;
import io.jmix.flowui.testassist.FlowuiTestAssistConfiguration;
import io.jmix.flowui.testassist.UiTest;
import io.jmix.flowui.testassist.UiTestUtils;
import io.jmix.flowui.view.ViewControllerUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Opens the cabinet and admin billing views (descriptor, data binding, charts) and checks they
 * show the viewer's own data. Runs as the {@code @UiTest} system user, so the seeded token is
 * owned by "system".
 */
@UiTest(viewBasePackages = {"io.jmix.aibilly.view", "io.jmix.aibilly.test_support.view"})
@SpringBootTest(classes = {AibillyTestConfiguration.class, FlowuiTestAssistConfiguration.class})
@ActiveProfiles("test")
class BillingViewsUiTest {

    @Autowired
    ViewNavigators viewNavigators;
    @Autowired
    DataManager dataManager;
    @Autowired
    SystemAuthenticator systemAuthenticator;
    @Autowired
    AppSettings appSettings;
    @Autowired
    CurrentAuthentication currentAuthentication;
    @Autowired
    io.jmix.core.security.UserRepository userRepository;

    BillingTestData data;
    String owner;
    String grantee;

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings, userRepository);
        owner = currentAuthentication.getUser().getUsername();
        grantee = "grantee-" + java.util.UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        data.cleanUp(owner, grantee);
    }

    @Test
    void apiTokenListShowsOwnTokens() {
        data.token(owner, "laptop", BillingTestData.newPlainToken());

        viewNavigators.view(UiTestUtils.getCurrentView(), ApiTokenListView.class).navigate();
        ApiTokenListView view = UiTestUtils.getCurrentView();

        CollectionContainer<ApiToken> dc = ViewControllerUtils.getViewData(view).getContainer("apiTokensDc");
        assertThat(dc.getItems()).extracting(ApiToken::getName).contains("laptop");
    }

    @Test
    void usageViewShowsTheCurrentMonth() {
        ApiToken token = data.token(owner, "laptop", BillingTestData.newPlainToken());
        data.usage(token, OffsetDateTime.now(ZoneOffset.UTC), 120, 30);

        viewNavigators.view(UiTestUtils.getCurrentView(), ApiUsageView.class).navigate();
        ApiUsageView view = UiTestUtils.getCurrentView();

        CollectionContainer<BillingDailyUsage> daily = ViewControllerUtils.getViewData(view).getContainer("dailyDc");
        assertThat(daily.getItems()).isNotEmpty();
        assertThat(daily.getItems().stream().mapToLong(BillingDailyUsage::getPromptTokens).sum()).isEqualTo(120);
    }

    @Test
    void adminViewsOpen() {
        viewNavigators.view(UiTestUtils.getCurrentView(), BillingAdminView.class).navigate();
        assertThat((Object) UiTestUtils.getCurrentView()).isInstanceOf(BillingAdminView.class);

        viewNavigators.view(UiTestUtils.getCurrentView(), BillingSettingsView.class).navigate();
        BillingSettingsView settings = UiTestUtils.getCurrentView();
        InstanceContainer<BillingSettings> dc = ViewControllerUtils.getViewData(settings).getContainer("billingSettingsDc");
        assertThat(dc.getItem().getMaxOutputTokens()).isEqualTo(16384L);
        assertThat(dc.getItem().getLoopGuardTailChars()).isEqualTo(400);

        viewNavigators.view(UiTestUtils.getCurrentView(), io.jmix.aibilly.view.billing.GatewayAdminView.class).navigate();
        assertThat((Object) UiTestUtils.getCurrentView()).isInstanceOf(io.jmix.aibilly.view.billing.GatewayAdminView.class);
    }

    @Test
    void adminViewListsPersonalTokenGrants() {
        data.user(grantee);
        data.grant(grantee, PersonalTokenGrantSource.ADMIN);

        viewNavigators.view(UiTestUtils.getCurrentView(), BillingAdminView.class).navigate();
        BillingAdminView view = UiTestUtils.getCurrentView();

        CollectionContainer<PersonalTokenGrant> dc =
                ViewControllerUtils.getViewData(view).getContainer("personalTokenGrantsDc");
        assertThat(dc.getItems()).extracting(PersonalTokenGrant::getUsername).contains(grantee);
    }
}
