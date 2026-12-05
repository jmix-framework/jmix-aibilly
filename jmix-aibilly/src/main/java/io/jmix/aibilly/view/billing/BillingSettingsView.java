package io.jmix.aibilly.view.billing;

import com.vaadin.flow.component.dependency.CssImport;
import com.vaadin.flow.component.ClickEvent;
import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.aibilly.view.api.ApiTokenIssueDialog;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.appsettings.AppSettings;
import io.jmix.flowui.Dialogs;
import io.jmix.flowui.Notifications;
import io.jmix.flowui.action.DialogAction;
import io.jmix.flowui.component.grid.DataGrid;
import io.jmix.flowui.kit.action.ActionPerformedEvent;
import io.jmix.flowui.kit.component.button.JmixButton;
import io.jmix.flowui.model.CollectionLoader;
import io.jmix.flowui.model.InstanceContainer;
import io.jmix.flowui.view.Install;
import io.jmix.flowui.view.MessageBundle;
import io.jmix.flowui.view.StandardView;
import io.jmix.flowui.view.Subscribe;
import io.jmix.flowui.view.ViewComponent;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The one place an administrator configures API billing: default prices and currency, default
 * monthly quotas for users and for applications, the output token cap, the loop guard, the
 * concurrency limits and the upstream timeout ({@link BillingSettings}, a jmix-appsettings row
 * saved through {@link AppSettings}); per-model price overrides; per-user quota overrides; and
 * billing applications with their tokens (issued here, shown once, revocable).
 */
@CssImport("./aibilly/aibilly.css")
@Route(value = "aibilly/aibilly-settings", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_BillingSettingsView")
@ViewDescriptor(path = "billing-settings-view.xml")
public class BillingSettingsView extends StandardView {

    @Autowired
    private AppSettings appSettings;
    @Autowired
    private ApiTokenService apiTokenService;
    @Autowired
    private ApiTokenIssueDialog issueDialog;
    @Autowired
    private Notifications notifications;
    @Autowired
    private Dialogs dialogs;

    @ViewComponent
    private MessageBundle messageBundle;
    @ViewComponent
    private InstanceContainer<BillingSettings> billingSettingsDc;
    @ViewComponent
    private DataGrid<BillingApplication> applicationsDataGrid;
    @ViewComponent
    private DataGrid<ApiToken> applicationTokensDataGrid;
    @ViewComponent
    private CollectionLoader<ApiToken> applicationTokensDl;

    /**
     * The settings row is put into the container directly: an instance loader without an entity
     * id or a query does not load, even with a load delegate installed.
     */
    @Subscribe
    public void onBeforeShow(final BeforeShowEvent event) {
        billingSettingsDc.setItem(appSettings.load(BillingSettings.class));
    }

    @Subscribe("saveSettingsBtn")
    public void onSaveSettingsBtnClick(final ClickEvent<JmixButton> event) {
        appSettings.save(billingSettingsDc.getItem());
        billingSettingsDc.setItem(appSettings.load(BillingSettings.class));
        notifications.create(messageBundle.getMessage("billingSettingsView.saved"))
                .withType(Notifications.Type.SUCCESS).show();
    }

    @Subscribe("applicationsDataGrid.issueToken")
    public void onApplicationsDataGridIssueToken(final ActionPerformedEvent event) {
        BillingApplication application = applicationsDataGrid.getSingleSelectedItem();
        if (application == null) {
            return;
        }
        issueDialog.open(messageBundle.formatMessage("billingSettingsView.issueToken.header", application.getName()),
                (name, expiresAt) -> apiTokenService.issueForApplication(application.getId(), name, expiresAt),
                applicationTokensDl::load);
    }

    @Subscribe("applicationTokensDataGrid.revokeAppToken")
    public void onApplicationTokensDataGridRevokeAppToken(final ActionPerformedEvent event) {
        ApiToken token = applicationTokensDataGrid.getSingleSelectedItem();
        if (token == null || Boolean.TRUE.equals(token.getRevoked())) {
            return;
        }
        dialogs.createOptionDialog()
                .withHeader(messageBundle.getMessage("billingSettingsView.revoke.confirmTitle"))
                .withText(messageBundle.formatMessage("billingSettingsView.revoke.confirmText", token.getName()))
                .withActions(
                        new DialogAction(DialogAction.Type.YES).withHandler(e -> {
                            apiTokenService.revokeAsAdministrator(token.getId());
                            applicationTokensDl.load();
                        }),
                        new DialogAction(DialogAction.Type.NO))
                .open();
    }

    @Install(to = "applicationTokensDataGrid.revokeAppToken", subject = "enabledRule")
    private boolean applicationTokensDataGridRevokeAppTokenEnabledRule() {
        ApiToken selected = applicationTokensDataGrid.getSingleSelectedItem();
        return selected != null && !Boolean.TRUE.equals(selected.getRevoked());
    }
}
