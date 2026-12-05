package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.ContentFilterRule;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;

/**
 * Create/edit a {@link ContentFilterRule} (administrator only), opened as a dialog from
 * {@link GatewayAdminView}.
 */
@Route(value = "aibilly/content-filter-rule/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_ContentFilterRule.detail")
@ViewDescriptor(path = "content-filter-rule-detail-view.xml")
@EditedEntityContainer("contentFilterRuleDc")
@DialogMode(width = "40em")
public class ContentFilterRuleDetailView extends StandardDetailView<ContentFilterRule> {
}
