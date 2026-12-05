package io.jmix.aibilly.view.api;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.datetimepicker.DateTimePicker;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.icon.Icon;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import io.jmix.aibilly.service.ApiTokenService;
import io.jmix.aibilly.service.IssuedApiToken;
import io.jmix.core.Messages;
import io.jmix.flowui.Notifications;
import io.jmix.flowui.component.UiComponentUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.BiFunction;

/**
 * The two-step "issue an API token" dialog shared by the user's API tokens screen (personal
 * tokens) and the administrator's billing settings (application tokens): first a name and an
 * optional expiry, then the plain token shown exactly once, read-only, with a copy button. What
 * actually issues the token is the caller's {@code issuer}, so the dialog itself grants nothing.
 */
@Component("aibilly_ApiTokenIssueDialog")
public class ApiTokenIssueDialog {

    private static final String GROUP = "io.jmix.aibilly.view.api";

    private final Messages messages;
    private final Notifications notifications;

    public ApiTokenIssueDialog(Messages messages, Notifications notifications) {
        this.messages = messages;
        this.notifications = notifications;
    }

    /**
     * Opens the dialog.
     *
     * @param header   the first step's title
     * @param issuer   issues the token from (name, expiry or {@code null})
     * @param onIssued runs after a token was issued (e.g. reload a grid)
     */
    public void open(String header, BiFunction<String, @Nullable OffsetDateTime, IssuedApiToken> issuer,
                     Runnable onIssued) {
        Dialog dialog = new Dialog();
        dialog.setHeaderTitle(header);
        dialog.setCloseOnEsc(true);
        dialog.setCloseOnOutsideClick(false);
        dialog.setMinWidth("min(30em, 90vw)");
        showForm(dialog, issuer, onIssued);
        dialog.open();
    }

    private String msg(String key) {
        return messages.getMessage(GROUP, key);
    }

    private void showForm(Dialog dialog, BiFunction<String, @Nullable OffsetDateTime, IssuedApiToken> issuer,
                          Runnable onIssued) {
        TextField nameField = new TextField(msg("apiTokenListView.create.name"));
        nameField.setRequired(true);
        nameField.setMaxLength(ApiTokenService.MAX_NAME_LENGTH);
        nameField.setPlaceholder(msg("apiTokenListView.create.namePlaceholder"));
        nameField.setWidthFull();

        DateTimePicker expiryPicker = new DateTimePicker(msg("apiTokenListView.create.expires"));
        expiryPicker.setHelperText(msg("apiTokenListView.create.expiresHelper"));
        expiryPicker.setMin(LocalDateTime.now());
        expiryPicker.setWidthFull();

        Button cancel = new Button(msg("apiTokenListView.create.cancel"), e -> dialog.close());
        Button confirm = new Button(msg("apiTokenListView.create.confirm"));
        confirm.addThemeVariants(ButtonVariant.PRIMARY);
        confirm.addClickListener(e -> {
            String name = nameField.getValue() == null ? "" : nameField.getValue().trim();
            if (name.isEmpty()) {
                nameField.setInvalid(true);
                nameField.setErrorMessage(msg("apiTokenListView.create.nameRequired"));
                return;
            }
            LocalDateTime chosen = expiryPicker.getValue();
            OffsetDateTime expiresAt = null;
            if (chosen != null) {
                if (!chosen.isAfter(LocalDateTime.now())) {
                    notifications.create(msg("apiTokenListView.create.expiryInvalid"))
                            .withThemeVariant(NotificationVariant.ERROR).show();
                    return;
                }
                expiresAt = chosen.atZone(ZoneId.systemDefault()).toOffsetDateTime()
                        .withOffsetSameInstant(ZoneOffset.UTC);
            }
            IssuedApiToken issued = issuer.apply(name, expiresAt);
            onIssued.run();
            showIssued(dialog, issued);
        });

        VerticalLayout content = new VerticalLayout(nameField, expiryPicker);
        content.setPadding(false);
        dialog.add(content);
        dialog.getFooter().add(confirm, cancel);
        nameField.focus();
    }

    /**
     * Step two: the plain token, read-only with a copy button, and the warning that it is never
     * shown again. Copying happens only on the user's click.
     */
    private void showIssued(Dialog dialog, IssuedApiToken issued) {
        dialog.removeAll();
        dialog.getFooter().removeAll();
        dialog.setHeaderTitle(msg("apiTokenListView.issued.header"));

        String plain = issued.plainToken();
        TextField tokenField = new TextField(msg("apiTokenListView.issued.token"));
        tokenField.setValue(plain);
        tokenField.setReadOnly(true);
        tokenField.setWidthFull();
        tokenField.addClassName("aibilly-token-field");

        Button copy = new Button(new Icon(VaadinIcon.COPY));
        copy.addThemeVariants(ButtonVariant.TERTIARY);
        copy.setTooltipText(msg("apiTokenListView.copy"));
        copy.addClickListener(e -> UiComponentUtils.copyToClipboard(plain)
                .then(result -> tokenField.setHelperText(msg("apiTokenListView.copied"))));
        tokenField.setSuffixComponent(copy);

        Span warning = new Span(msg("apiTokenListView.issued.warning"));
        warning.addClassName("aibilly-notice");

        Button close = new Button(msg("apiTokenListView.issued.close"), e -> dialog.close());
        close.addThemeVariants(ButtonVariant.PRIMARY);

        VerticalLayout content = new VerticalLayout(warning, tokenField);
        content.setPadding(false);
        dialog.add(content);
        dialog.getFooter().add(close);
    }
}
