package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.security.BillingAdministrationContext;
import io.jmix.aibilly.service.model.BillingDailyUsage;
import io.jmix.aibilly.service.model.BillingEndUserUsage;
import io.jmix.aibilly.service.model.BillingSubjectType;
import io.jmix.aibilly.service.model.BillingSubjectUsage;
import io.jmix.aibilly.service.model.BillingTokenUsage;
import io.jmix.core.DataManager;
import io.jmix.core.Metadata;
import io.jmix.core.entity.KeyValueEntity;
import io.jmix.core.security.AccessDeniedException;
import io.jmix.core.security.CurrentAuthentication;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.jmix.aibilly.service.BillingQuotaService.asLong;

/**
 * The read side of billing: a user's own month (tiles, daily series, per-token breakdown) for
 * the cabinet, and every billing subject's month totals — users and applications — for the
 * administrator.
 * <p>
 * The owner-facing methods take the user from {@link CurrentAuthentication} — never a parameter
 * — so a cabinet can only ever show its viewer's own figures (application usage has no
 * {@code username} and never appears there). Every query filters or groups on the withheld
 * {@code username}, so all run unconstrained. The cross-subject report checks
 * {@link BillingAdministrationContext} itself. Sums are grouped by model so each model's tokens
 * are priced at that model's price, else its provider's price, else the default (estimates at
 * current prices — unlike provider budgets and cost quotas, which use the cost recorded at
 * request time); daily bucketing happens in Java, so every database computes the same series.
 */
@Component("aibilly_BillingReportService")
public class BillingReportService {

    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd");

    private final DataManager dataManager;
    private final Metadata metadata;
    private final CurrentAuthentication currentAuthentication;
    private final BillingQuotaService quotaService;
    private final BillingSettingsProvider settingsProvider;
    private final ApiTokenService apiTokenService;
    private final Clock clock;

    public BillingReportService(DataManager dataManager, Metadata metadata,
                                CurrentAuthentication currentAuthentication, BillingQuotaService quotaService,
                                BillingSettingsProvider settingsProvider, ApiTokenService apiTokenService) {
        this.dataManager = dataManager;
        this.metadata = metadata;
        this.currentAuthentication = currentAuthentication;
        this.quotaService = quotaService;
        this.settingsProvider = settingsProvider;
        this.apiTokenService = apiTokenService;
        this.clock = Clock.systemUTC();
    }

    /**
     * @param period the month
     * @return the current user's headline figures for it
     */
    public BillingMonthSummary summaryForCurrentUser(BillingPeriod period) {
        return summary(currentUsername(), period);
    }

    /**
     * @param period the month
     * @return one point per day of the month (up to today for the current month), zeros included
     */
    public List<BillingDailyUsage> dailyForCurrentUser(BillingPeriod period) {
        return daily(currentUsername(), period);
    }

    /**
     * @param period the month
     * @return the current user's usage per token, biggest first
     */
    public List<BillingTokenUsage> tokensForCurrentUser(BillingPeriod period) {
        return tokens(currentUsername(), period);
    }

    /**
     * Every billing subject's totals for the month — users and applications — biggest first,
     * plus subjects with a quota of their own but no usage. Administrator only.
     *
     * @param period the month
     * @param type   only this kind of subject, or {@code null} for both
     * @param search case-insensitive substring of the username / application name or code, or
     *               {@code null} / blank for all
     * @return per-subject totals
     * @throws AccessDeniedException without {@link BillingAdministrationContext}
     */
    public List<BillingSubjectUsage> subjectsForAdministration(BillingPeriod period, @Nullable BillingSubjectType type,
                                                               @Nullable String search) {
        if (!apiTokenService.administrationPermitted()) {
            throw new AccessDeniedException("specific", BillingAdministrationContext.NAME);
        }
        BillingPricing pricing = settingsProvider.current();
        List<KeyValueEntity> rows = dataManager.unconstrained().loadValues(
                        "select u.username, a.id, u.model, p.id, count(u), sum(u.promptTokens), sum(u.completionTokens)"
                                + " from aibilly_ApiUsageRecord u left join u.application a left join u.upstream p"
                                + " where u.requestedAt >= :from and u.requestedAt < :to"
                                + " group by u.username, a.id, u.model, p.id")
                .properties("username", "applicationId", "model", "upstreamId", "requests", "prompt", "completion")
                .parameter("from", period.from())
                .parameter("to", period.to())
                .list();

        Map<String, Long> userOverrides = new HashMap<>();
        for (ApiQuotaOverride override : dataManager.unconstrained().load(ApiQuotaOverride.class).all().list()) {
            userOverrides.put(override.getUsername(), Math.max(0L, override.getMonthlyTokenQuota()));
        }
        Map<UUID, BillingApplication> applications = new HashMap<>();
        for (BillingApplication app : dataManager.unconstrained().load(BillingApplication.class).all().list()) {
            applications.put(app.getId(), app);
        }

        Map<String, Totals> bySubject = new LinkedHashMap<>();
        for (KeyValueEntity row : rows) {
            UUID applicationId = row.getValue("applicationId");
            String username = row.getValue("username");
            String key = applicationId != null ? "app:" + applicationId : "user:" + username;
            Totals totals = bySubject.computeIfAbsent(key, k -> new Totals(username, applicationId));
            totals.add(pricing, row.getValue("model"), row.getValue("upstreamId"), asLong(row.getValue("requests")),
                    asLong(row.getValue("prompt")), asLong(row.getValue("completion")));
        }
        userOverrides.keySet().forEach(u -> bySubject.computeIfAbsent("user:" + u, k -> new Totals(u, null)));
        applications.values().stream().filter(a -> a.getMonthlyTokenQuota() != null)
                .forEach(a -> bySubject.computeIfAbsent("app:" + a.getId(), k -> new Totals(null, a.getId())));

        String needle = search == null || search.isBlank() ? null : search.trim().toLowerCase(Locale.ROOT);
        List<BillingSubjectUsage> result = new ArrayList<>();
        for (Totals totals : bySubject.values()) {
            BillingSubjectUsage usage = metadata.create(BillingSubjectUsage.class);
            if (totals.applicationId != null) {
                BillingApplication app = applications.get(totals.applicationId);
                usage.setSubjectType(BillingSubjectType.APPLICATION);
                usage.setApplicationId(totals.applicationId);
                usage.setSubject(app != null ? app.getName() : String.valueOf(totals.applicationId));
                usage.setSubjectCode(app != null ? app.getCode() : "");
                Long own = app != null ? app.getMonthlyTokenQuota() : null;
                usage.setQuota(own != null ? own : pricing.defaultApplicationMonthlyTokenQuota());
            } else {
                usage.setSubjectType(BillingSubjectType.USER);
                usage.setSubject(String.valueOf(totals.username));
                usage.setSubjectCode(String.valueOf(totals.username));
                usage.setQuota(userOverrides.getOrDefault(totals.username, pricing.defaultMonthlyTokenQuota()));
            }
            if (type != null && usage.getSubjectType() != type) {
                continue;
            }
            if (needle != null && !usage.getSubject().toLowerCase(Locale.ROOT).contains(needle)
                    && !usage.getSubjectCode().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            usage.setRequests(totals.requests);
            usage.setPromptTokens(totals.prompt);
            usage.setCompletionTokens(totals.completion);
            usage.setTotalTokens(totals.prompt + totals.completion);
            usage.setCost(BillingPricing.round(totals.cost));
            result.add(usage);
        }
        result.sort(Comparator.comparing(BillingSubjectUsage::getTotalTokens).reversed()
                .thenComparing(BillingSubjectUsage::getSubject));
        return result;
    }

    /**
     * One application's month broken down by the end user its caller attributed each request to,
     * biggest first; requests that named no end user form one row with a {@code null} end user.
     * Administrator only.
     *
     * @param period        the month
     * @param applicationId the application
     * @return per-end-user totals
     * @throws AccessDeniedException without {@link BillingAdministrationContext}
     */
    public List<BillingEndUserUsage> endUsersForAdministration(BillingPeriod period, UUID applicationId) {
        if (!apiTokenService.administrationPermitted()) {
            throw new AccessDeniedException("specific", BillingAdministrationContext.NAME);
        }
        BillingPricing pricing = settingsProvider.current();
        List<KeyValueEntity> rows = dataManager.unconstrained().loadValues(
                        "select u.endUser, u.model, p.id, count(u), sum(u.promptTokens), sum(u.completionTokens)"
                                + " from aibilly_ApiUsageRecord u left join u.upstream p"
                                + " where u.application.id = :applicationId"
                                + " and u.requestedAt >= :from and u.requestedAt < :to"
                                + " group by u.endUser, u.model, p.id")
                .properties("endUser", "model", "upstreamId", "requests", "prompt", "completion")
                .parameter("applicationId", applicationId)
                .parameter("from", period.from())
                .parameter("to", period.to())
                .list();
        Map<Optional<String>, Totals> byEndUser = new LinkedHashMap<>();
        for (KeyValueEntity row : rows) {
            String endUser = row.getValue("endUser");
            byEndUser.computeIfAbsent(Optional.ofNullable(endUser), k -> new Totals(null, applicationId))
                    .add(pricing, row.getValue("model"), row.getValue("upstreamId"), asLong(row.getValue("requests")),
                            asLong(row.getValue("prompt")), asLong(row.getValue("completion")));
        }
        List<BillingEndUserUsage> result = new ArrayList<>();
        byEndUser.forEach((endUser, totals) -> {
            BillingEndUserUsage usage = metadata.create(BillingEndUserUsage.class);
            usage.setEndUser(endUser.orElse(null));
            usage.setRequests(totals.requests);
            usage.setPromptTokens(totals.prompt);
            usage.setCompletionTokens(totals.completion);
            usage.setTotalTokens(totals.prompt + totals.completion);
            usage.setCost(BillingPricing.round(totals.cost));
            result.add(usage);
        });
        result.sort(Comparator.comparing(BillingEndUserUsage::getTotalTokens).reversed()
                .thenComparing(BillingEndUserUsage::getEndUser, Comparator.nullsLast(Comparator.naturalOrder())));
        return result;
    }

    BillingMonthSummary summary(String username, BillingPeriod period) {
        List<KeyValueEntity> rows = dataManager.unconstrained().loadValues(
                        "select u.model, p.id, count(u), sum(u.promptTokens), sum(u.completionTokens)"
                                + " from aibilly_ApiUsageRecord u left join u.upstream p"
                                + " where u.username = :username and u.requestedAt >= :from and u.requestedAt < :to"
                                + " group by u.model, p.id")
                .properties("model", "upstreamId", "requests", "prompt", "completion")
                .parameter("username", username)
                .parameter("from", period.from())
                .parameter("to", period.to())
                .list();
        BillingPricing pricing = settingsProvider.current();
        Totals totals = new Totals(username, null);
        for (KeyValueEntity row : rows) {
            totals.add(pricing, row.getValue("model"), row.getValue("upstreamId"), asLong(row.getValue("requests")),
                    asLong(row.getValue("prompt")), asLong(row.getValue("completion")));
        }
        return new BillingMonthSummary(period, totals.requests, totals.prompt, totals.completion,
                quotaService.effectiveQuota(username), BillingPricing.round(totals.cost), pricing.currency());
    }

    List<BillingDailyUsage> daily(String username, BillingPeriod period) {
        List<KeyValueEntity> rows = dataManager.unconstrained().loadValues(
                        "select u.requestedAt, u.promptTokens, u.completionTokens from aibilly_ApiUsageRecord u"
                                + " where u.username = :username and u.requestedAt >= :from and u.requestedAt < :to")
                .properties("requestedAt", "prompt", "completion")
                .parameter("username", username)
                .parameter("from", period.from())
                .parameter("to", period.to())
                .list();
        LocalDate first = period.month().atDay(1);
        LocalDate today = LocalDate.now(clock.withZone(BillingPeriod.ZONE));
        LocalDate last = period.month().atEndOfMonth();
        if (!today.isBefore(first) && today.isBefore(last)) {
            last = today;
        }
        Map<LocalDate, long[]> buckets = new LinkedHashMap<>();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            buckets.put(day, new long[2]);
        }
        for (KeyValueEntity row : rows) {
            OffsetDateTime at = row.getValue("requestedAt");
            if (at == null) {
                continue;
            }
            long[] bucket = buckets.computeIfAbsent(at.withOffsetSameInstant(BillingPeriod.ZONE).toLocalDate(),
                    d -> new long[2]);
            bucket[0] += asLong(row.getValue("prompt"));
            bucket[1] += asLong(row.getValue("completion"));
        }
        List<BillingDailyUsage> points = new ArrayList<>(buckets.size());
        buckets.forEach((day, sums) -> {
            BillingDailyUsage point = metadata.create(BillingDailyUsage.class);
            point.setDay(day);
            point.setLabel(DAY_LABEL.format(day));
            point.setPromptTokens(sums[0]);
            point.setCompletionTokens(sums[1]);
            points.add(point);
        });
        return points;
    }

    List<BillingTokenUsage> tokens(String username, BillingPeriod period) {
        List<KeyValueEntity> rows = dataManager.unconstrained().loadValues(
                        "select t.id, t.name, t.tokenPrefix, t.revoked, u.model, p.id, count(u),"
                                + " sum(u.promptTokens), sum(u.completionTokens)"
                                + " from aibilly_ApiUsageRecord u join u.token t left join u.upstream p"
                                + " where u.username = :username and u.requestedAt >= :from and u.requestedAt < :to"
                                + " group by t.id, t.name, t.tokenPrefix, t.revoked, u.model, p.id")
                .properties("tokenId", "name", "prefix", "revoked", "model", "upstreamId", "requests", "prompt", "completion")
                .parameter("username", username)
                .parameter("from", period.from())
                .parameter("to", period.to())
                .list();
        BillingPricing pricing = settingsProvider.current();
        Map<UUID, Totals> byToken = new LinkedHashMap<>();
        Map<UUID, KeyValueEntity> tokenRow = new HashMap<>();
        for (KeyValueEntity row : rows) {
            UUID tokenId = row.getValue("tokenId");
            tokenRow.putIfAbsent(tokenId, row);
            byToken.computeIfAbsent(tokenId, id -> new Totals(username, null))
                    .add(pricing, row.getValue("model"), row.getValue("upstreamId"), asLong(row.getValue("requests")),
                            asLong(row.getValue("prompt")), asLong(row.getValue("completion")));
        }
        List<BillingTokenUsage> result = new ArrayList<>(byToken.size());
        byToken.forEach((tokenId, totals) -> {
            KeyValueEntity row = tokenRow.get(tokenId);
            BillingTokenUsage usage = metadata.create(BillingTokenUsage.class);
            usage.setTokenName(row.getValue("name"));
            usage.setTokenPrefix(row.getValue("prefix"));
            usage.setRevoked(Boolean.TRUE.equals(row.getValue("revoked")));
            usage.setRequests(totals.requests);
            usage.setPromptTokens(totals.prompt);
            usage.setCompletionTokens(totals.completion);
            usage.setTotalTokens(totals.prompt + totals.completion);
            usage.setCost(BillingPricing.round(totals.cost));
            result.add(usage);
        });
        result.sort(Comparator.comparing(BillingTokenUsage::getTotalTokens).reversed());
        return result;
    }

    private String currentUsername() {
        return currentAuthentication.getUser().getUsername();
    }

    /**
     * Accumulates one subject's (or token's) per-model rows, pricing each model separately.
     */
    private static final class Totals {

        private final @Nullable String username;
        private final @Nullable UUID applicationId;
        private long requests;
        private long prompt;
        private long completion;
        private BigDecimal cost = BigDecimal.ZERO;

        private Totals(@Nullable String username, @Nullable UUID applicationId) {
            this.username = username;
            this.applicationId = applicationId;
        }

        private void add(BillingPricing pricing, @Nullable String model, @Nullable UUID upstreamId, long requests,
                         long prompt, long completion) {
            this.requests += requests;
            this.prompt += prompt;
            this.completion += completion;
            this.cost = this.cost.add(pricing.rawCost(model, upstreamId, prompt, completion));
        }
    }
}
