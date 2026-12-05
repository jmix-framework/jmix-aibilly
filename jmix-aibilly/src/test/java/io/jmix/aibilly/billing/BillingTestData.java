package io.jmix.aibilly.billing;

import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.ApiUsageRecord;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.entity.BillingModelPrice;
import io.jmix.aibilly.entity.BillingSettings;
import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.service.ApiTokenCodec;
import io.jmix.appsettings.AppSettings;
import io.jmix.core.DataManager;
import io.jmix.core.security.InMemoryUserRepository;
import io.jmix.core.security.SystemAuthenticator;
import io.jmix.core.security.UserRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Seeds and cleans billing rows for tests, under the system user. Every username a test uses
 * should be unique to it; {@link #cleanUp(String...)} removes usage rows, tokens, overrides,
 * personal-token grants and in-memory test users for those users in FK-safe order and resets the billing
 * settings. A personal token made by {@link #token} comes with its owner's grant (personal tokens
 * are opt-in), so it authenticates like a real entitled user's.
 */
final class BillingTestData {

    private final DataManager dataManager;
    private final SystemAuthenticator systemAuthenticator;
    private final AppSettings appSettings;
    private final @Nullable InMemoryUserRepository users;

    BillingTestData(DataManager dataManager, SystemAuthenticator systemAuthenticator, AppSettings appSettings) {
        this(dataManager, systemAuthenticator, appSettings, null);
    }

    BillingTestData(DataManager dataManager, SystemAuthenticator systemAuthenticator, AppSettings appSettings,
                    @Nullable UserRepository userRepository) {
        this.dataManager = dataManager;
        this.systemAuthenticator = systemAuthenticator;
        this.appSettings = appSettings;
        this.users = userRepository instanceof InMemoryUserRepository inMemory ? inMemory : null;
    }

    ApiToken token(String username, String name, String plain) {
        grant(username, PersonalTokenGrantSource.ADMIN);
        return systemAuthenticator.withSystem(() -> {
            ApiToken token = dataManager.create(ApiToken.class);
            token.setUsername(username);
            token.setName(name);
            token.setTokenPrefix(ApiTokenCodec.displayPrefix(plain));
            token.setTokenHash(ApiTokenCodec.hash(plain));
            return dataManager.save(token);
        });
    }

    /**
     * Entitles a user to personal API tokens (idempotent per source).
     */
    void grant(String username, PersonalTokenGrantSource source) {
        systemAuthenticator.runWithSystem(() -> {
            boolean exists = dataManager.load(PersonalTokenGrant.class)
                    .query("select g from aibilly_PersonalTokenGrant g where g.username = :u and g.source = :s")
                    .parameter("u", username).parameter("s", source.getId())
                    .optional().isPresent();
            if (!exists) {
                PersonalTokenGrant grant = dataManager.create(PersonalTokenGrant.class);
                grant.setUsername(username);
                grant.setSource(source);
                dataManager.save(grant);
            }
        });
    }

    void ungrant(String username) {
        systemAuthenticator.runWithSystem(() -> dataManager.remove(dataManager.load(PersonalTokenGrant.class)
                .query("select g from aibilly_PersonalTokenGrant g where g.username = :u").parameter("u", username)
                .list().toArray()));
    }

    /**
     * A user known to the application's user repository (the test app's in-memory one).
     */
    UserDetails user(String username) {
        if (users == null) {
            throw new IllegalStateException("Construct BillingTestData with the InMemoryUserRepository");
        }
        UserDetails user = User.withUsername(username).password("{noop}x").build();
        users.addUser(user);
        return user;
    }

    static String newPlainToken() {
        return ApiTokenCodec.generate(new SecureRandom());
    }

    void usage(ApiToken token, OffsetDateTime at, long prompt, long completion) {
        systemAuthenticator.runWithSystem(() -> {
            ApiUsageRecord row = dataManager.create(ApiUsageRecord.class);
            row.setToken(token);
            row.setUsername(token.getUsername());
            row.setRequestedAt(at);
            row.setEndpoint("/v1/chat/completions");
            row.setModel("m");
            row.setPromptTokens(prompt);
            row.setCompletionTokens(completion);
            row.setUsageReported(true);
            row.setStatusCode(200);
            dataManager.save(row);
        });
    }

    BillingApplication application(String code, Long quota, Integer maxConcurrent) {
        return systemAuthenticator.withSystem(() -> {
            BillingApplication app = dataManager.create(BillingApplication.class);
            app.setName("App " + code);
            app.setCode(code);
            app.setMonthlyTokenQuota(quota);
            app.setMaxConcurrentRequests(maxConcurrent);
            return dataManager.save(app);
        });
    }

    void setActive(BillingApplication application, boolean active) {
        systemAuthenticator.runWithSystem(() -> {
            BillingApplication app = dataManager.load(BillingApplication.class).id(application.getId()).one();
            app.setActive(active);
            dataManager.save(app);
        });
    }

    void applicationUsage(BillingApplication application, ApiToken token, OffsetDateTime at, String model,
                          long prompt, long completion) {
        applicationUsage(application, token, at, model, prompt, completion, null);
    }

    void applicationUsage(BillingApplication application, ApiToken token, OffsetDateTime at, String model,
                          long prompt, long completion, @org.jspecify.annotations.Nullable String endUser) {
        systemAuthenticator.runWithSystem(() -> {
            ApiUsageRecord row = dataManager.create(ApiUsageRecord.class);
            row.setToken(token);
            row.setApplication(application);
            row.setEndUser(endUser);
            row.setRequestedAt(at);
            row.setEndpoint("/v1/chat/completions");
            row.setModel(model);
            row.setPromptTokens(prompt);
            row.setCompletionTokens(completion);
            row.setUsageReported(true);
            row.setStatusCode(200);
            dataManager.save(row);
        });
    }

    void modelPrice(String model, String prompt, String completion) {
        systemAuthenticator.runWithSystem(() -> {
            BillingModelPrice price = dataManager.create(BillingModelPrice.class);
            price.setModel(model);
            price.setPromptPricePerMillion(new BigDecimal(prompt));
            price.setCompletionPricePerMillion(new BigDecimal(completion));
            dataManager.save(price);
        });
    }

    List<ApiUsageRecord> usageOfApplication(BillingApplication application) {
        return systemAuthenticator.withSystem(() -> dataManager.load(ApiUsageRecord.class)
                .query("select u from aibilly_ApiUsageRecord u where u.application.id = :a order by u.requestedAt")
                .parameter("a", application.getId())
                .list());
    }

    void cleanUpApplications(BillingApplication... applications) {
        systemAuthenticator.runWithSystem(() -> {
            for (BillingApplication app : applications) {
                dataManager.remove(dataManager.load(ApiUsageRecord.class)
                        .query("select u from aibilly_ApiUsageRecord u where u.application.id = :a").parameter("a", app.getId())
                        .list().toArray());
                dataManager.remove(dataManager.load(ApiToken.class)
                        .query("select t from aibilly_ApiToken t where t.application.id = :a").parameter("a", app.getId())
                        .list().toArray());
                dataManager.load(BillingApplication.class).id(app.getId()).optional().ifPresent(dataManager::remove);
            }
            dataManager.remove(dataManager.load(BillingModelPrice.class).all().list().toArray());
        });
    }

    void quotaOverride(String username, long quota) {
        systemAuthenticator.runWithSystem(() -> {
            ApiQuotaOverride override = dataManager.create(ApiQuotaOverride.class);
            override.setUsername(username);
            override.setMonthlyTokenQuota(quota);
            dataManager.save(override);
        });
    }

    void settings(String promptPrice, String completionPrice, long defaultQuota) {
        systemAuthenticator.runWithSystem(() -> {
            BillingSettings settings = appSettings.load(BillingSettings.class);
            settings.setPromptPricePerMillion(new BigDecimal(promptPrice));
            settings.setCompletionPricePerMillion(new BigDecimal(completionPrice));
            settings.setCurrency("EUR");
            settings.setDefaultMonthlyTokenQuota(defaultQuota);
            appSettings.save(settings);
        });
    }

    List<ApiUsageRecord> usageOf(String username) {
        return systemAuthenticator.withSystem(() -> dataManager.load(ApiUsageRecord.class)
                .query("select u from aibilly_ApiUsageRecord u where u.username = :u order by u.requestedAt")
                .parameter("u", username)
                .list());
    }

    void cleanUp(String... usernames) {
        systemAuthenticator.runWithSystem(() -> {
            for (String username : usernames) {
                dataManager.remove(dataManager.load(ApiUsageRecord.class)
                        .query("select u from aibilly_ApiUsageRecord u where u.username = :u").parameter("u", username)
                        .list().toArray());
                dataManager.remove(dataManager.load(ApiToken.class)
                        .query("select t from aibilly_ApiToken t where t.username = :u").parameter("u", username)
                        .list().toArray());
                dataManager.remove(dataManager.load(ApiQuotaOverride.class)
                        .query("select q from aibilly_ApiQuotaOverride q where q.username = :u").parameter("u", username)
                        .list().toArray());
                dataManager.remove(dataManager.load(PersonalTokenGrant.class)
                        .query("select g from aibilly_PersonalTokenGrant g where g.username = :u").parameter("u", username)
                        .list().toArray());
                if (users != null) {
                    users.getByUsernameLike(username).stream()
                            .filter(u -> u.getUsername().equals(username))
                            .toList()
                            .forEach(users::removeUser);
                }
            }
            BillingSettings settings = appSettings.load(BillingSettings.class);
            settings.setPromptPricePerMillion(BigDecimal.ZERO);
            settings.setCompletionPricePerMillion(BigDecimal.ZERO);
            settings.setCurrency("USD");
            settings.setDefaultMonthlyTokenQuota(0L);
            settings.setDefaultApplicationMonthlyTokenQuota(0L);
            appSettings.save(settings);
        });
    }
}
