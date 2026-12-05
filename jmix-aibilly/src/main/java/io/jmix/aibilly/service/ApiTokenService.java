package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.security.role.PersonalApiTokenRole;
import io.jmix.aibilly.security.BillingAdministrationContext;
import io.jmix.core.AccessManager;
import io.jmix.core.DataManager;
import io.jmix.core.FetchPlan;
import io.jmix.core.UnconstrainedDataManager;
import io.jmix.core.security.AccessDeniedException;
import io.jmix.core.security.CurrentAuthentication;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * API tokens for the LLM billing proxy: a user entitled to personal tokens (an opt-in grant, see
 * {@link PersonalTokenAccessService}) issues, lists and revokes their own personal tokens; an administrator issues and revokes application tokens and revokes anyone's; the
 * proxy authenticates a presented token to its billing subject.
 * <p>
 * Ownership: the owner {@code username} and the
 * {@code tokenHash} are withheld from the chat role at attribute level, so every write that sets
 * or reads them runs through {@link UnconstrainedDataManager}, owner-scoped in code. The owner's
 * own list is a plain constrained entity load (a {@code WHERE} on a withheld attribute is
 * allowed for entity loads).
 */
@Component("aibilly_ApiTokenService")
public class ApiTokenService {

    /**
     * Longest accepted token name — matches the {@code NAME} column.
     */
    public static final int MAX_NAME_LENGTH = 100;

    /**
     * {@code lastUsedAt} is written at most this often per token, so a busy agent firing
     * parallel requests does not turn every call into a row update.
     */
    static final Duration LAST_USED_RESOLUTION = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(ApiTokenService.class);

    private final DataManager dataManager;
    private final CurrentAuthentication currentAuthentication;
    private final AccessManager accessManager;
    private final PersonalTokenAccessService personalTokenAccess;
    private final SecureRandom secureRandom = new SecureRandom();

    public ApiTokenService(DataManager dataManager, CurrentAuthentication currentAuthentication,
                           AccessManager accessManager, PersonalTokenAccessService personalTokenAccess) {
        this.dataManager = dataManager;
        this.currentAuthentication = currentAuthentication;
        this.accessManager = accessManager;
        this.personalTokenAccess = personalTokenAccess;
    }

    /**
     * The current user's tokens, newest first, revoked ones included (shown as such).
     *
     * @return the owner's tokens
     */
    public List<ApiToken> loadForCurrentUser() {
        return dataManager.load(ApiToken.class)
                .query("select t from aibilly_ApiToken t where t.username = :username order by t.createdDate desc")
                .parameter("username", currentUsername())
                .list();
    }

    /**
     * Issues a new token for the current user. The returned plain value is the only copy.
     *
     * @param name      a label the owner chooses (trimmed, 1..{@value #MAX_NAME_LENGTH} chars)
     * @param expiresAt when it stops working, or {@code null} for never; must be in the future
     * @return the saved row together with the plain token
     * @throws AccessDeniedException    when no {@code PersonalTokenGrant} entitles the current user
     *                                  (the opt-in {@code personal-api-tokens} role)
     * @throws IllegalArgumentException on a blank/too long name or a past expiry
     */
    public IssuedApiToken issue(String name, @Nullable OffsetDateTime expiresAt) {
        if (!personalTokenAccess.currentUserEntitled()) {
            throw new AccessDeniedException("specific", PersonalApiTokenRole.CODE);
        }
        String trimmed = validName(name);
        validExpiry(expiresAt);
        String plain = ApiTokenCodec.generate(secureRandom);

        UnconstrainedDataManager unconstrained = dataManager.unconstrained();
        ApiToken token = unconstrained.create(ApiToken.class);
        token.setUsername(currentUsername());
        token.setName(trimmed);
        token.setTokenPrefix(ApiTokenCodec.displayPrefix(plain));
        token.setTokenHash(ApiTokenCodec.hash(plain));
        token.setExpiresAt(expiresAt);
        token.setRevoked(false);
        return new IssuedApiToken(unconstrained.save(token), plain);
    }

    /**
     * Issues a token for a billing application — the administrator's action; users never can.
     * The returned plain value ({@code jai_app_...}) is the only copy.
     *
     * @param applicationId the application
     * @param name          a label (trimmed, 1..{@value #MAX_NAME_LENGTH} chars)
     * @param expiresAt     when it stops working, or {@code null} for never; must be in the future
     * @return the saved row together with the plain token
     * @throws AccessDeniedException    without {@link BillingAdministrationContext}
     * @throws IllegalArgumentException on a bad name/expiry or an unknown application
     */
    public IssuedApiToken issueForApplication(UUID applicationId, String name, @Nullable OffsetDateTime expiresAt) {
        requireAdministration();
        String trimmed = validName(name);
        validExpiry(expiresAt);
        UnconstrainedDataManager unconstrained = dataManager.unconstrained();
        BillingApplication application = unconstrained.load(BillingApplication.class).id(applicationId).optional()
                .orElseThrow(() -> new IllegalArgumentException("Unknown billing application " + applicationId));
        String plain = ApiTokenCodec.generateApplication(secureRandom);
        ApiToken token = unconstrained.create(ApiToken.class);
        token.setApplication(application);
        token.setName(trimmed);
        token.setTokenPrefix(ApiTokenCodec.displayPrefix(plain));
        token.setTokenHash(ApiTokenCodec.hash(plain));
        token.setExpiresAt(expiresAt);
        token.setRevoked(false);
        return new IssuedApiToken(unconstrained.save(token), plain);
    }

    /**
     * An application's tokens, newest first — administrator only.
     *
     * @param applicationId the application
     * @return its tokens
     * @throws AccessDeniedException without {@link BillingAdministrationContext}
     */
    public List<ApiToken> loadForApplication(UUID applicationId) {
        requireAdministration();
        return dataManager.unconstrained().load(ApiToken.class)
                .query("select t from aibilly_ApiToken t where t.application.id = :app order by t.createdDate desc")
                .parameter("app", applicationId)
                .list();
    }

    /**
     * Revokes one of the current user's tokens. Idempotent.
     *
     * @param tokenId the token to revoke
     * @throws IllegalArgumentException if the current user does not own it
     */
    public void revoke(UUID tokenId) {
        ApiToken owned = dataManager.unconstrained().load(ApiToken.class)
                .query("select t from aibilly_ApiToken t where t.id = :id and t.username = :username")
                .parameter("id", tokenId)
                .parameter("username", currentUsername())
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("Token " + tokenId + " is not owned by the current user"));
        markRevoked(owned);
    }

    /**
     * Revokes any user's token — the administrator's action.
     *
     * @param tokenId the token to revoke
     * @throws AccessDeniedException if the current user lacks {@link BillingAdministrationContext}
     */
    public void revokeAsAdministrator(UUID tokenId) {
        requireAdministration();
        dataManager.unconstrained().load(ApiToken.class).id(tokenId).optional().ifPresent(this::markRevoked);
    }

    /**
     * Whether the current user holds the cross-user billing administration permission.
     *
     * @return {@code true} for an administrator
     */
    public boolean administrationPermitted() {
        BillingAdministrationContext context = new BillingAdministrationContext();
        accessManager.applyRegisteredConstraints(context);
        return context.isPermitted();
    }

    /**
     * Resolves a presented plain token to its owner, for the proxy. Unconstrained by design: the
     * caller is not a Jmix user yet, and the token itself is the credential. A revoked, expired
     * or unknown token resolves to empty — the reasons are deliberately not told apart — and so
     * do an application token whose application is deactivated and a personal token whose owner
     * is no longer entitled to personal tokens (no {@code PersonalTokenGrant} left).
     *
     * @param plainToken the value from {@code Authorization: Bearer} / {@code x-api-key}
     * @return the identity, or empty when the token does not authenticate
     */
    public Optional<ApiTokenIdentity> authenticate(String plainToken) {
        if (!ApiTokenCodec.isWellFormed(plainToken)) {
            return Optional.empty();
        }
        Optional<ApiToken> found = dataManager.unconstrained().load(ApiToken.class)
                .query("select t from aibilly_ApiToken t where t.tokenHash = :hash")
                .parameter("hash", ApiTokenCodec.hash(plainToken))
                .fetchPlan(fp -> fp.addFetchPlan(FetchPlan.BASE).add("application", FetchPlan.BASE))
                .optional();
        OffsetDateTime now = now();
        return found
                .filter(t -> !Boolean.TRUE.equals(t.getRevoked()))
                .filter(t -> t.getExpiresAt() == null || t.getExpiresAt().isAfter(now))
                .filter(t -> t.getApplication() == null ? personalTokenAccess.isEntitled(t.getUsername())
                        : Boolean.TRUE.equals(t.getApplication().getActive()))
                .map(t -> {
                    BillingApplication app = t.getApplication();
                    return app == null
                            ? ApiTokenIdentity.ofUser(t.getId(), t.getUsername(), t.getTokenPrefix(), t.getLastUsedAt())
                            : ApiTokenIdentity.ofApplication(t.getId(), app.getId(), app.getCode(),
                            app.getMaxConcurrentRequests(), t.getTokenPrefix(), t.getLastUsedAt());
                });
    }

    /**
     * Stamps {@code lastUsedAt}, at most once per {@link #LAST_USED_RESOLUTION}. Best effort: a
     * concurrent update of the same row (parallel requests) is ignored, never surfaced.
     *
     * @param identity the authenticated token
     */
    public void markUsed(ApiTokenIdentity identity) {
        OffsetDateTime now = now();
        OffsetDateTime last = identity.lastUsedAt();
        if (last != null && last.plus(LAST_USED_RESOLUTION).isAfter(now)) {
            return;
        }
        try {
            UnconstrainedDataManager unconstrained = dataManager.unconstrained();
            unconstrained.load(ApiToken.class).id(identity.tokenId()).optional().ifPresent(token -> {
                token.setLastUsedAt(now);
                unconstrained.saveWithoutReload(token);
            });
        } catch (RuntimeException e) {
            log.debug("Could not stamp lastUsedAt of API token {}: {}", identity.tokenPrefix(), e.toString());
        }
    }

    private void requireAdministration() {
        if (!administrationPermitted()) {
            throw new AccessDeniedException("specific", BillingAdministrationContext.NAME);
        }
    }

    private static String validName(String name) {
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Token name must be 1.." + MAX_NAME_LENGTH + " characters");
        }
        return trimmed;
    }

    private static void validExpiry(@Nullable OffsetDateTime expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(now())) {
            throw new IllegalArgumentException("Token expiry must be in the future");
        }
    }

    private void markRevoked(ApiToken token) {
        if (Boolean.TRUE.equals(token.getRevoked())) {
            return;
        }
        token.setRevoked(true);
        token.setRevokedAt(now());
        dataManager.unconstrained().saveWithoutReload(token);
    }

    private String currentUsername() {
        return currentAuthentication.getUser().getUsername();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
