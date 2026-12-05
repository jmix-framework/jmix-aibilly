package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.UpstreamAccess;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * Create/edit a {@link UpstreamAccess} (administrator only), opened as a dialog from
 * {@link GatewayAdminView}.
 */
@Route(value = "aibilly/upstream-access/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_UpstreamAccess.detail")
@ViewDescriptor(path = "upstream-access-detail-view.xml")
@EditedEntityContainer("upstreamAccessDc")
@DialogMode(width = "40em")
public class UpstreamAccessDetailView extends StandardDetailView<UpstreamAccess> {
}
