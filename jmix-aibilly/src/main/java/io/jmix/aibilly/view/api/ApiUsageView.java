package io.jmix.aibilly.view.api;

import com.vaadin.flow.component.dependency.CssImport;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.router.Route;
import io.jmix.aibilly.service.BillingMonthSummary;
import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.aibilly.service.BillingReportService;
import io.jmix.aibilly.service.model.BillingDailyUsage;
import io.jmix.aibilly.service.model.BillingTokenUsage;
import io.jmix.flowui.view.DefaultMainViewParent;
import io.jmix.core.LoadContext;
import io.jmix.core.security.CurrentAuthentication;
import io.jmix.flowui.component.select.JmixSelect;
import io.jmix.flowui.model.CollectionLoader;
import io.jmix.flowui.view.Install;
import io.jmix.flowui.view.MessageBundle;
import io.jmix.flowui.view.StandardView;
import io.jmix.flowui.view.Subscribe;
import io.jmix.flowui.view.Target;
import io.jmix.flowui.view.ViewComponent;
import io.jmix.flowui.view.ViewController;
import io.jmix.flowui.view.ViewDescriptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.text.NumberFormat;
import java.time.Clock;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The user's own API usage and estimated cost per billing month (UTC calendar month): headline
 * tiles (prompt / completion / total tokens, quota, remaining, cost), a daily stacked bar chart
 * and a per-token breakdown. Everything is computed for the current user by
 * {@link BillingReportService}; there is no way to name another user here.
 */
@CssImport("./aibilly/aibilly.css")
@Route(value = "aibilly/api-usage", layout = DefaultMainViewParent.class)
@ViewController(id = "aibilly_ApiUsageView")
@ViewDescriptor(path = "api-usage-view.xml")
public class ApiUsageView extends StandardView {

    /**
     * How many months back the period selector offers.
     */
    static final int MONTHS_OFFERED = 12;

    @Autowired
    private BillingReportService reportService;
    @Autowired
    private CurrentAuthentication currentAuthentication;

    @ViewComponent
    private MessageBundle messageBundle;
    @ViewComponent
    private JmixSelect<YearMonth> monthField;
    @ViewComponent
    private CollectionLoader<BillingDailyUsage> dailyDl;
    @ViewComponent
    private CollectionLoader<BillingTokenUsage> tokenUsageDl;
    @ViewComponent
    private Span promptValue;
    @ViewComponent
    private Span completionValue;
    @ViewComponent
    private Span totalValue;
    @ViewComponent
    private Span quotaValue;
    @ViewComponent
    private Span remainingValue;
    @ViewComponent
    private Span costValue;

    @Subscribe
    public void onInit(final InitEvent event) {
        YearMonth current = YearMonth.now(Clock.system(BillingPeriod.ZONE));
        List<YearMonth> months = new ArrayList<>(MONTHS_OFFERED);
        for (int i = 0; i < MONTHS_OFFERED; i++) {
            months.add(current.minusMonths(i));
        }
        Locale locale = currentAuthentication.getLocale();
        monthField.setItems(months);
        monthField.setItemLabelGenerator(month -> month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, locale)
                + " " + month.getYear());
        monthField.setValue(current);
        monthField.addValueChangeListener(e -> reload());
    }

    @Subscribe
    public void onBeforeShow(final BeforeShowEvent event) {
        reload();
    }

    @Install(to = "dailyDl", target = Target.DATA_LOADER)
    private List<BillingDailyUsage> dailyDlLoadDelegate(final LoadContext<BillingDailyUsage> context) {
        return reportService.dailyForCurrentUser(period());
    }

    @Install(to = "tokenUsageDl", target = Target.DATA_LOADER)
    private List<BillingTokenUsage> tokenUsageDlLoadDelegate(final LoadContext<BillingTokenUsage> context) {
        return reportService.tokensForCurrentUser(period());
    }

    /**
     * The selected month (the current one until the user picks another).
     *
     * @return the billing period shown
     */
    public BillingPeriod period() {
        YearMonth month = monthField.getValue();
        return BillingPeriod.of(month != null ? month : YearMonth.now(Clock.system(BillingPeriod.ZONE)));
    }

    private void reload() {
        BillingMonthSummary summary = reportService.summaryForCurrentUser(period());
        NumberFormat numbers = NumberFormat.getIntegerInstance(currentAuthentication.getLocale());
        promptValue.setText(numbers.format(summary.promptTokens()));
        completionValue.setText(numbers.format(summary.completionTokens()));
        totalValue.setText(numbers.format(summary.totalTokens()));
        if (summary.limited()) {
            quotaValue.setText(numbers.format(summary.quota()));
            remainingValue.setText(numbers.format(summary.remaining()));
        } else {
            quotaValue.setText(messageBundle.getMessage("apiUsageView.unlimited"));
            remainingValue.setText("∞");
        }
        costValue.setText(summary.cost().toPlainString() + " " + summary.currency());
        dailyDl.load();
        tokenUsageDl.load();
    }
}
