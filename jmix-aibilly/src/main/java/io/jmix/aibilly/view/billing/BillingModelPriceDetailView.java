package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.BillingModelPrice;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * Create/edit a {@link BillingModelPrice} (administrator only), opened as a dialog from
 * {@link BillingSettingsView}.
 */
@Route(value = "aibilly/billing-model-price/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_BillingModelPrice.detail")
@ViewDescriptor(path = "billing-model-price-detail-view.xml")
@EditedEntityContainer("billingModelPriceDc")
@DialogMode(width = "36em")
public class BillingModelPriceDetailView extends StandardDetailView<BillingModelPrice> {
}
