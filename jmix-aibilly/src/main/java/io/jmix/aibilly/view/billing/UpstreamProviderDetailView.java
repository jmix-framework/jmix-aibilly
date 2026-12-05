package io.jmix.aibilly.view.billing;

import com.vaadin.flow.router.Route;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.flowui.view.DialogMode;
import io.jmix.flowui.view.EditedEntityContainer;
import io.jmix.flowui.view.StandardDetailView;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.textfield.PasswordField;
import io.jmix.aibilly.service.gateway.SecretCipher;
import io.jmix.flowui.Notifications;
import io.jmix.flowui.view.MessageBundle;
import io.jmix.flowui.view.Subscribe;
import io.jmix.flowui.view.ViewComponent;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Create/edit a {@link UpstreamProvider} (administrator only), opened as a dialog from
 * {@link GatewayAdminView}.
 */
@Route(value = "aibilly/upstream-provider/:id", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_UpstreamProvider.detail")
@ViewDescriptor(path = "upstream-provider-detail-view.xml")
@EditedEntityContainer("upstreamProviderDc")
@DialogMode(width = "40em")
public class UpstreamProviderDetailView extends StandardDetailView<UpstreamProvider> {

    @Autowired
    private SecretCipher secretCipher;
    @Autowired
    private Notifications notifications;
    @ViewComponent
    private MessageBundle messageBundle;
    @ViewComponent
    private PasswordField newSecretField;
    @ViewComponent
    private Span secretStatus;

    /**
     * Shows only whether a secret is stored — never the secret itself.
     */
    @Subscribe
    public void onReady(final ReadyEvent event) {
        UpstreamProvider provider = getEditedEntity();
        secretStatus.setText(messageBundle.getMessage(Boolean.TRUE.equals(provider.getConfigManaged())
                ? "upstreamProviderDetailView.secretFromConfig"
                : provider.getSecretCiphertext() != null
                ? "upstreamProviderDetailView.secretSet" : "upstreamProviderDetailView.secretNotSet"));
    }

    /**
     * Encrypts a newly entered secret into the entity (write-only field); refuses to save it when
     * no encryption key is configured.
     */
    @Subscribe
    public void onBeforeSave(final BeforeSaveEvent event) {
        String secret = newSecretField.getValue();
        if (secret == null || secret.isBlank()) {
            return;
        }
        if (!secretCipher.configured()) {
            notifications.create(messageBundle.getMessage("upstreamProviderDetailView.noSecretKey"))
                    .withType(Notifications.Type.ERROR).show();
            event.preventSave();
            return;
        }
        getEditedEntity().setSecretCiphertext(secretCipher.encrypt(secret.trim()));
        newSecretField.clear();
    }
}
