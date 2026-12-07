package io.jmix.aibilly.view.api;

import com.vaadin.flow.component.dependency.CssImport;
import com.vaadin.flow.component.ClickEvent;
import com.vaadin.flow.component.html.Pre;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.data.renderer.ComponentRenderer;
import com.vaadin.flow.data.renderer.Renderer;
import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.aibilly.security.BillingAdministrationContext;
import io.jmix.aibilly.service.PersonalTokenAccessService;
import io.jmix.aibilly.view.billing.BillingAdminView;
import io.jmix.core.AccessManager;
import io.jmix.flowui.ViewNavigators;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.core.LoadContext;
import io.jmix.flowui.Dialogs;
import io.jmix.flowui.Notifications;
import io.jmix.flowui.action.DialogAction;
import io.jmix.flowui.component.UiComponentUtils;
import io.jmix.flowui.component.grid.DataGrid;
import io.jmix.flowui.component.textfield.TypedTextField;
import io.jmix.flowui.kit.action.ActionPerformedEvent;
import io.jmix.flowui.kit.component.button.JmixButton;
import io.jmix.flowui.model.CollectionLoader;
import io.jmix.flowui.view.Install;
import io.jmix.flowui.view.MessageBundle;
import io.jmix.flowui.view.StandardListView;
import io.jmix.flowui.view.Subscribe;
import io.jmix.flowui.view.Supply;
import io.jmix.flowui.view.Target;
import io.jmix.flowui.view.ViewComponent;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * The user's API tokens for the metering LLM proxy: how to connect (the OpenAI-compatible base
 * URL and a usage snippet), the list of their own tokens, issuing a new one (name + optional
 * expiry; the plain token is shown exactly once, with a copy button) and revoking one. All reads
 * and writes go through {@link ApiTokenService}, which scopes them to the current user.
 */
@CssImport("./aibilly/aibilly.css")
@Route(value = "aibilly/api-tokens", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_ApiTokenListView")
@ViewDescriptor(path = "api-token-list-view.xml")
public class ApiTokenListView extends StandardListView<ApiToken> {

    @Autowired
    private ApiTokenService apiTokenService;
    @Autowired
    private ApiBaseUrlResolver baseUrlResolver;
    @Autowired
    private Dialogs dialogs;
    @Autowired
    private Notifications notifications;
    @Autowired
    private ApiTokenIssueDialog issueDialog;
    @Autowired
    private PersonalTokenAccessService personalTokenAccessService;
    @Autowired
    private AccessManager accessManager;
    @Autowired
    private ViewNavigators viewNavigators;

    @ViewComponent
    private MessageBundle messageBundle;
    @ViewComponent
    private CollectionLoader<ApiToken> apiTokensDl;
    @ViewComponent
    private DataGrid<ApiToken> apiTokensDataGrid;
    @ViewComponent
    private TypedTextField<String> baseUrlField;
    @ViewComponent
    private Pre usageSnippet;
    @ViewComponent
    private Span disabledNotice;
    @ViewComponent
    private JmixButton createTokenBtn;
    @ViewComponent
    private HorizontalLayout notEntitledNotice;
    @ViewComponent
    private JmixButton openGrantsBtn;

    @Subscribe
    public void onInit(final InitEvent event) {
        String baseUrl = baseUrlResolver.openAiBaseUrl();
        baseUrlField.setValue(baseUrl);
        usageSnippet.setText(messageBundle.formatMessage("apiTokenListView.snippet", baseUrl, baseUrlResolver.origin()));
        boolean enabled = baseUrlResolver.apiEnabled();
        disabledNotice.setVisible(!enabled);
        // the role opens this screen; issuing needs the grant itself (an administrator's blanket
        // grant opens the screen too, but is not a personal-token grant)
        boolean entitled = personalTokenAccessService.currentUserEntitled();
        createTokenBtn.setEnabled(enabled && entitled);
        // without a grant the button alone gives no clue why it is off: say so, and offer an
        // administrator the screen where grants are given
        notEntitledNotice.setVisible(enabled && !entitled);
        openGrantsBtn.setVisible(enabled && !entitled && canAdministerBilling());
    }

    @Subscribe("openGrantsBtn")
    public void onOpenGrantsBtnClick(final ClickEvent<JmixButton> event) {
        viewNavigators.view(this, BillingAdminView.class).navigate();
    }

    private boolean canAdministerBilling() {
        BillingAdministrationContext context = new BillingAdministrationContext();
        accessManager.applyRegisteredConstraints(context);
        return context.isPermitted();
    }

    /**
     * Feeds the grid with the current user's tokens (owner-scoped in the service).
     *
     * @param context the loader's context (unused — the service owns the query)
     * @return the owner's tokens, newest first
     */
    @Install(to = "apiTokensDl", target = Target.DATA_LOADER)
    private List<ApiToken> apiTokensDlLoadDelegate(final LoadContext<ApiToken> context) {
        return apiTokenService.loadForCurrentUser();
    }

    @Supply(to = "apiTokensDataGrid.status", subject = "renderer")
    private Renderer<ApiToken> statusRenderer() {
        return new ComponentRenderer<>(token -> {
            Span badge = new Span(messageBundle.getMessage("apiTokenListView.status." + status(token)));
            badge.getElement().getThemeList().add("badge");
            if (!"active".equals(status(token))) {
                badge.getElement().getThemeList().add("contrast");
            } else {
                badge.getElement().getThemeList().add("success");
            }
            return badge;
        });
    }

    @Install(to = "apiTokensDataGrid.revoke", subject = "enabledRule")
    private boolean apiTokensDataGridRevokeEnabledRule() {
        ApiToken selected = apiTokensDataGrid.getSingleSelectedItem();
        return selected != null && !Boolean.TRUE.equals(selected.getRevoked());
    }

    @Subscribe("copyBaseUrlBtn")
    public void onCopyBaseUrlBtnClick(final ClickEvent<JmixButton> event) {
        UiComponentUtils.copyToClipboard(baseUrlField.getValue())
                .then(result -> notifications.create(messageBundle.getMessage("apiTokenListView.copied")).show());
    }

    @Subscribe("apiTokensDataGrid.revoke")
    public void onApiTokensDataGridRevoke(final ActionPerformedEvent event) {
        ApiToken token = apiTokensDataGrid.getSingleSelectedItem();
        if (token == null) {
            return;
        }
        dialogs.createOptionDialog()
                .withHeader(messageBundle.getMessage("apiTokenListView.revoke.confirmTitle"))
                .withText(messageBundle.formatMessage("apiTokenListView.revoke.confirmText", token.getName()))
                .withActions(
                        new DialogAction(DialogAction.Type.YES).withHandler(e -> {
                            apiTokenService.revoke(token.getId());
                            apiTokensDl.load();
                        }),
                        new DialogAction(DialogAction.Type.NO))
                .open();
    }

    @Subscribe("createTokenBtn")
    public void onCreateTokenBtnClick(final ClickEvent<JmixButton> event) {
        issueDialog.open(messageBundle.getMessage("apiTokenListView.create.header"),
                apiTokenService::issue, apiTokensDl::load);
    }

    private static String status(ApiToken token) {
        if (Boolean.TRUE.equals(token.getRevoked())) {
            return "revoked";
        }
        if (token.getExpiresAt() != null && !token.getExpiresAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
            return "expired";
        }
        return "active";
    }
}
