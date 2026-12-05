package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * Create/edit one user's monthly API token quota override (administrator only), opened as a
 * dialog from {@link BillingSettingsView}.
 */
@Route(value = "aibilly/api-quota-overrides/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_ApiQuotaOverride.detail")
@ViewDescriptor(path = "api-quota-override-detail-view.xml")
@EditedEntityContainer("apiQuotaOverrideDc")
@DialogMode(width = "36em")
public class ApiQuotaOverrideDetailView extends StandardDetailView<ApiQuotaOverride> {
}
