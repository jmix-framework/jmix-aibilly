package io.jmix.aibilly.view.billing;

import com.vaadin.flow.component.dependency.CssImport;
import com.vaadin.flow.component.ClickEvent;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.data.renderer.Renderer;
import com.vaadin.flow.data.renderer.TextRenderer;
import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.aibilly.service.BillingReportService;
import io.jmix.aibilly.service.PersonalTokenAccessService;
import io.jmix.aibilly.service.PersonalTokenAccessService.GrantCandidate;
import io.jmix.aibilly.service.model.BillingEndUserUsage;
import io.jmix.aibilly.service.model.BillingSubjectType;
import io.jmix.aibilly.service.model.BillingSubjectUsage;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.core.LoadContext;
import io.jmix.core.security.CurrentAuthentication;
import io.jmix.flowui.Dialogs;
import io.jmix.flowui.UiComponents;
import io.jmix.flowui.action.DialogAction;
import io.jmix.flowui.app.inputdialog.DialogActions;
import io.jmix.flowui.app.inputdialog.DialogOutcome;
import io.jmix.flowui.app.inputdialog.InputParameter;
import io.jmix.flowui.component.combobox.JmixComboBox;
import io.jmix.flowui.component.grid.DataGrid;
import io.jmix.flowui.component.select.JmixSelect;
import io.jmix.flowui.component.textfield.TypedTextField;
import io.jmix.flowui.kit.action.ActionPerformedEvent;
import io.jmix.flowui.model.CollectionContainer;
import io.jmix.flowui.model.CollectionLoader;
import io.jmix.flowui.model.InstanceContainer;
import io.jmix.flowui.view.Install;
import io.jmix.flowui.view.MessageBundle;
import io.jmix.flowui.view.StandardView;
import io.jmix.flowui.view.Supply;
import io.jmix.flowui.view.Subscribe;
import io.jmix.flowui.view.Target;
import io.jmix.flowui.view.ViewComponent;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The administrator's API usage screen: every billing subject's — users' and applications' —
 * usage and estimated cost for a month (filterable by subject kind and a search string), and
 * every issued API token with a revoke action. Prices, quotas, limits and applications are on
 * {@link BillingSettingsView}. Reached by the gateway administrator (view policy via
 * {@code AibillyAdminRole}); the cross-subject read and the revoke additionally check
 * {@code BillingAdministrationContext} in the services. The last section grants and withdraws
 * personal API tokens (the opt-in {@code personal-api-tokens} role): administrator grants made
 * here, and the identity provider's ones recorded at login, shown read-only.
 */
@CssImport("./aibilly/aibilly.css")
@Route(value = "aibilly/api-billing", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_BillingAdminView")
@ViewDescriptor(path = "billing-admin-view.xml")
public class BillingAdminView extends StandardView {

    @Autowired
    private BillingReportService reportService;
    @Autowired
    private ApiTokenService apiTokenService;
    @Autowired
    private CurrentAuthentication currentAuthentication;
    @Autowired
    private Dialogs dialogs;
    @Autowired
    private PersonalTokenAccessService personalTokenAccessService;
    @Autowired
    private UiComponents uiComponents;

    @ViewComponent
    private MessageBundle messageBundle;
    @ViewComponent
    private JmixSelect<YearMonth> monthField;
    @ViewComponent
    private JmixSelect<BillingSubjectType> subjectTypeField;
    @ViewComponent
    private TypedTextField<String> searchField;
    @ViewComponent
    private CollectionLoader<BillingSubjectUsage> subjectUsageDl;
    @ViewComponent
    private CollectionContainer<BillingSubjectUsage> subjectUsageDc;
    @ViewComponent
    private CollectionLoader<BillingEndUserUsage> endUserUsageDl;
    @ViewComponent
    private CollectionLoader<ApiToken> apiTokensDl;
    @ViewComponent
    private DataGrid<ApiToken> apiTokensDataGrid;
    @ViewComponent
    private CollectionLoader<PersonalTokenGrant> personalTokenGrantsDl;
    @ViewComponent
    private DataGrid<PersonalTokenGrant> personalTokenGrantsDataGrid;

    private Map<String, String> userNames = Map.of();

    @Subscribe
    public void onInit(final InitEvent event) {
        YearMonth current = YearMonth.now(Clock.system(BillingPeriod.ZONE));
        List<YearMonth> months = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            months.add(current.minusMonths(i));
        }
        Locale locale = currentAuthentication.getLocale();
        monthField.setItems(months);
        monthField.setItemLabelGenerator(month -> month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, locale)
                + " " + month.getYear());
        monthField.setValue(current);
        monthField.addValueChangeListener(e -> {
            subjectUsageDl.load();
            endUserUsageDl.load();
        });
        subjectTypeField.addValueChangeListener(e -> subjectUsageDl.load());
        searchField.addValueChangeListener(e -> subjectUsageDl.load());
    }

    @Install(to = "subjectUsageDl", target = Target.DATA_LOADER)
    private List<BillingSubjectUsage> subjectUsageDlLoadDelegate(final LoadContext<BillingSubjectUsage> context) {
        YearMonth month = monthField.getValue();
        return reportService.subjectsForAdministration(
                BillingPeriod.of(month != null ? month : YearMonth.now(Clock.system(BillingPeriod.ZONE))),
                subjectTypeField.getValue(), searchField.getTypedValue());
    }

    @Subscribe(id = "subjectUsageDc", target = Target.DATA_CONTAINER)
    public void onSubjectUsageDcItemChange(final InstanceContainer.ItemChangeEvent<BillingSubjectUsage> event) {
        endUserUsageDl.load();
    }

    /**
     * The selected application's month by end user; empty unless an application row is selected.
     */
    @Install(to = "endUserUsageDl", target = Target.DATA_LOADER)
    private List<BillingEndUserUsage> endUserUsageDlLoadDelegate(final LoadContext<BillingEndUserUsage> context) {
        BillingSubjectUsage selected = subjectUsageDc.getItemOrNull();
        if (selected == null || selected.getApplicationId() == null) {
            return List.of();
        }
        YearMonth month = monthField.getValue();
        return reportService.endUsersForAdministration(
                BillingPeriod.of(month != null ? month : YearMonth.now(Clock.system(BillingPeriod.ZONE))),
                selected.getApplicationId());
    }

    @Supply(to = "endUserUsageDataGrid.endUser", subject = "renderer")
    private Renderer<BillingEndUserUsage> endUserUsageDataGridEndUserRenderer() {
        return new TextRenderer<>(usage -> usage.getEndUser() != null ? usage.getEndUser()
                : messageBundle.getMessage("endUserNone"));
    }

    @Subscribe("apiTokensDataGrid.revokeToken")
    public void onApiTokensDataGridRevokeToken(final ActionPerformedEvent event) {
        ApiToken token = apiTokensDataGrid.getSingleSelectedItem();
        if (token == null || Boolean.TRUE.equals(token.getRevoked())) {
            return;
        }
        String owner = token.getApplication() != null ? token.getApplication().getName() : token.getUsername();
        dialogs.createOptionDialog()
                .withHeader(messageBundle.getMessage("billingAdminView.revoke.confirmTitle"))
                .withText(messageBundle.formatMessage("billingAdminView.revoke.confirmText", token.getName(), owner))
                .withActions(
                        new DialogAction(DialogAction.Type.YES).withHandler(e -> {
                            apiTokenService.revokeAsAdministrator(token.getId());
                            apiTokensDl.load();
                        }),
                        new DialogAction(DialogAction.Type.NO))
                .open();
    }

    @Install(to = "apiTokensDataGrid.revokeToken", subject = "enabledRule")
    private boolean apiTokensDataGridRevokeTokenEnabledRule() {
        ApiToken selected = apiTokensDataGrid.getSingleSelectedItem();
        return selected != null && !Boolean.TRUE.equals(selected.getRevoked());
    }

    @Install(to = "personalTokenGrantsDl", target = Target.DATA_LOADER)
    private List<PersonalTokenGrant> personalTokenGrantsDlLoadDelegate(final LoadContext<PersonalTokenGrant> context) {
        userNames = personalTokenAccessService.userDisplayNames();
        return personalTokenAccessService.loadForAdministration();
    }

    @Supply(to = "personalTokenGrantsDataGrid.user", subject = "renderer")
    private Renderer<PersonalTokenGrant> personalTokenGrantsDataGridUserRenderer() {
        return new TextRenderer<>(grant -> userNames.getOrDefault(grant.getUsername(), grant.getUsername()));
    }

    @Subscribe(id = "grantBtn", subject = "clickListener")
    public void onGrantBtnClick(final ClickEvent<Button> event) {
        List<GrantCandidate> candidates = personalTokenAccessService.loadGrantCandidates();
        dialogs.createInputDialog(this)
                .withHeader(messageBundle.getMessage("billingAdminView.grant.header"))
                .withParameters(
                        InputParameter.parameter("user")
                                .withLabel(messageBundle.getMessage("billingAdminView.grantUser"))
                                .withRequired(true)
                                .withField(() -> {
                                    JmixComboBox<GrantCandidate> field = uiComponents.create(JmixComboBox.class);
                                    field.setItems(candidates);
                                    field.setItemLabelGenerator(GrantCandidate::displayName);
                                    field.setWidthFull();
                                    return field;
                                }),
                        InputParameter.stringParameter("note")
                                .withLabel(messageBundle.getMessage("billingAdminView.grant.note")))
                .withActions(DialogActions.OK_CANCEL)
                .withCloseListener(closeEvent -> {
                    if (closeEvent.closedWith(DialogOutcome.OK)) {
                        GrantCandidate user = closeEvent.getValue("user");
                        if (user != null) {
                            personalTokenAccessService.grant(user.username(), closeEvent.getValue("note"));
                            personalTokenGrantsDl.load();
                        }
                    }
                })
                .open();
    }

    @Subscribe("personalTokenGrantsDataGrid.withdrawGrant")
    public void onPersonalTokenGrantsDataGridWithdrawGrant(final ActionPerformedEvent event) {
        PersonalTokenGrant grant = personalTokenGrantsDataGrid.getSingleSelectedItem();
        if (grant == null || grant.getSource() != PersonalTokenGrantSource.ADMIN) {
            return;
        }
        dialogs.createOptionDialog()
                .withHeader(messageBundle.getMessage("billingAdminView.withdraw.confirmTitle"))
                .withText(messageBundle.formatMessage("billingAdminView.withdraw.confirmText",
                        userNames.getOrDefault(grant.getUsername(), grant.getUsername())))
                .withActions(
                        new DialogAction(DialogAction.Type.YES).withHandler(e -> {
                            personalTokenAccessService.withdraw(grant.getId());
                            personalTokenGrantsDl.load();
                        }),
                        new DialogAction(DialogAction.Type.NO))
                .open();
    }

    /**
     * Only an administrator's grant is withdrawn here; the identity provider's follows its role.
     */
    @Install(to = "personalTokenGrantsDataGrid.withdrawGrant", subject = "enabledRule")
    private boolean personalTokenGrantsDataGridWithdrawGrantEnabledRule() {
        PersonalTokenGrant selected = personalTokenGrantsDataGrid.getSingleSelectedItem();
        return selected != null && selected.getSource() == PersonalTokenGrantSource.ADMIN;
    }
}
