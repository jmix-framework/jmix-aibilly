package io.jmix.aibilly.view.billing;

import com.vaadin.flow.component.dependency.CssImport;
import com.vaadin.flow.router.Route;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.StandardView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * The administrator's LLM gateway configuration: upstream providers (local and external), model
 * routes, per-subject access grants / denials and per-provider quotas, and the custom
 * content-filter rules. Everything is edited in dialog detail views; the built-in filter rules
 * and the internal-host list are described on the screen and in the billing settings.
 */
@CssImport("./aibilly/aibilly.css")
@Route(value = "aibilly/api-gateway", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_GatewayAdminView")
@ViewDescriptor(path = "gateway-admin-view.xml")
public class GatewayAdminView extends StandardView {
}
