package io.jmix.aibilly.billing;

import io.jmix.aibilly.AibillyTestConfiguration;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.view.api.ApiTokenListView;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.CurrentAuthentication;
import io.jmix.core.security.SystemAuthenticator;
import io.jmix.flowui.ViewNavigators;
import com.vaadin.flow.component.Component;
import io.jmix.flowui.kit.component.button.JmixButton;
import io.jmix.flowui.testassist.FlowuiTestAssistConfiguration;
import io.jmix.flowui.testassist.UiTest;
import io.jmix.flowui.testassist.UiTestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the API switched on, the token screen offers issuing only to a user holding a
 * personal-token grant (the {@code @UiTest} system user here). The upstream is never contacted:
 * opening the screen does not reach the proxy.
 */
@UiTest(viewBasePackages = {"io.jmix.aibilly.view", "io.jmix.aibilly.test_support.view"})
@SpringBootTest(classes = {AibillyTestConfiguration.class, FlowuiTestAssistConfiguration.class},
        properties = {
                "jmix.aibilly.enabled=true",
                                "jmix.aibilly.secret-key=test-secret-key"
        })
@ActiveProfiles("test")
class ApiTokenIssueUiTest {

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

    BillingTestData data;
    String owner;

    @BeforeEach
    void setUp() {
        data = new BillingTestData(dataManager, systemAuthenticator, appSettings);
        owner = currentAuthentication.getUser().getUsername();
    }

    @AfterEach
    void tearDown() {
        data.cleanUp(owner);
    }

    @Test
    void issuingIsNotOfferedWithoutAGrant() {
        viewNavigators.view(UiTestUtils.getCurrentView(), ApiTokenListView.class).navigate();
        JmixButton create = UiTestUtils.getComponent(UiTestUtils.getCurrentView(), "createTokenBtn");
        assertThat(create.isEnabled()).isFalse();
        // the page says why, instead of a silently disabled button
        Component notice = UiTestUtils.getComponent(UiTestUtils.getCurrentView(), "notEntitledNotice");
        assertThat(notice.isVisible()).isTrue();
    }

    @Test
    void issuingIsOfferedWithAGrant() {
        data.grant(owner, PersonalTokenGrantSource.ADMIN);
        viewNavigators.view(UiTestUtils.getCurrentView(), ApiTokenListView.class).navigate();
        JmixButton create = UiTestUtils.getComponent(UiTestUtils.getCurrentView(), "createTokenBtn");
        assertThat(create.isEnabled()).isTrue();
        Component notice = UiTestUtils.getComponent(UiTestUtils.getCurrentView(), "notEntitledNotice");
        assertThat(notice.isVisible()).isFalse();
    }
}
