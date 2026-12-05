package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * Create/edit a {@link BillingApplication} (administrator only), opened as a dialog from
 * {@link BillingSettingsView}.
 */
@Route(value = "aibilly/billing-application/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_BillingApplication.detail")
@ViewDescriptor(path = "billing-application-detail-view.xml")
@EditedEntityContainer("billingApplicationDc")
@DialogMode(width = "36em")
public class BillingApplicationDetailView extends StandardDetailView<BillingApplication> {
}
