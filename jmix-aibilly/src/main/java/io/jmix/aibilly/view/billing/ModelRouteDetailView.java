package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.ModelRoute;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * Create/edit a {@link ModelRoute} (administrator only), opened as a dialog from
 * {@link GatewayAdminView}.
 */
@Route(value = "aibilly/model-route/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_ModelRoute.detail")
@ViewDescriptor(path = "model-route-detail-view.xml")
@EditedEntityContainer("modelRouteDc")
@DialogMode(width = "40em")
public class ModelRouteDetailView extends StandardDetailView<ModelRoute> {
}
