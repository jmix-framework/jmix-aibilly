package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.PersonalTokenGrantSource;
import io.jmix.aibilly.security.BillingAdministrationContext;
import io.jmix.core.AccessManager;
import io.jmix.core.MetadataTools;
import io.jmix.core.entity.EntityValues;
import io.jmix.core.DataManager;
import io.jmix.core.UnconstrainedDataManager;
import io.jmix.core.security.AccessDeniedException;
import io.jmix.core.security.CurrentAuthentication;
import io.jmix.core.security.UserRepository;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Who may issue and use personal API tokens — the opt-in {@code personal-api-tokens} role
 * ({@code PersonalApiTokenRole}). A user is entitled while at least one {@link PersonalTokenGrant}
 * exists for them: an administrator's grant made in the application, or the identity provider's
 * role recorded at sign-in ({@link #recordIdentityProviderRole}). The grants, not the session's
 * roles, are what {@code ApiTokenService} checks on issue and on every proxy request: the proxy
 * has no session, and a withdrawn grant must stop tokens at once.
 * <p>
 * Reads and the login-time recording are unconstrained (the caller is the proxy or the login
 * flow, not a Jmix user). Granting, withdrawing and listing are administration, gated by
 * {@link BillingAdministrationContext} like the other cross-user billing operations.
 */
@Component("aibilly_PersonalTokenAccessService")
public class PersonalTokenAccessService {

    public static final int MAX_NOTE_LENGTH = 500;

    private static final Logger log = LoggerFactory.getLogger(PersonalTokenAccessService.class);

    private final UnconstrainedDataManager dataManager;
    private final CurrentAuthentication currentAuthentication;
    private final AccessManager accessManager;
    private final UserRepository userRepository;
    private final MetadataTools metadataTools;

    public PersonalTokenAccessService(DataManager dataManager, CurrentAuthentication currentAuthentication,
                                      AccessManager accessManager, UserRepository userRepository,
                                      MetadataTools metadataTools) {
        this.dataManager = dataManager.unconstrained();
        this.currentAuthentication = currentAuthentication;
        this.accessManager = accessManager;
        this.userRepository = userRepository;
        this.metadataTools = metadataTools;
    }

    /**
     * A user the administration screen can grant personal API tokens to.
     *
     * @param username    the username (what tokens and grants are keyed by)
     * @param displayName the user's instance name when the user is a Jmix entity, else the username
     */
    public record GrantCandidate(String username, String displayName) {
    }

    /**
     * @param username a user ({@code sub}), or {@code null}
     * @return whether any grant entitles that user to personal API tokens
     */
    public boolean isEntitled(@Nullable String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        return dataManager.loadValue(
                        "select count(g) from aibilly_PersonalTokenGrant g where g.username = :username", Long.class)
                .parameter("username", username)
                .one() > 0;
    }

    /**
     * @return whether the current user is entitled to personal API tokens
     */
    public boolean currentUserEntitled() {
        return isEntitled(currentAuthentication.getUser().getUsername());
    }

    /**
     * @param username a user
     * @return whether an administrator granted that user personal API tokens in the application
     */
    public boolean hasAdministratorGrant(String username) {
        return find(username, PersonalTokenGrantSource.ADMIN).isPresent();
    }

    /**
     * Records at login whether the identity provider assigns the role: adds the user's
     * {@link PersonalTokenGrantSource#IDP IDP} grant when it does, removes it when it does not.
     * An administrator's grant is never touched here.
     *
     * @param username the user signing in
     * @param assigned whether the signed-in user's authorities carry the personal-token role
     */
    public void recordIdentityProviderRole(String username, boolean assigned) {
        Optional<PersonalTokenGrant> existing = find(username, PersonalTokenGrantSource.IDP);
        if (assigned && existing.isEmpty()) {
            PersonalTokenGrant grant = dataManager.create(PersonalTokenGrant.class);
            grant.setUsername(username);
            grant.setSource(PersonalTokenGrantSource.IDP);
            try {
                dataManager.save(grant);
            } catch (RuntimeException e) {
                // two logins at the same moment: the unique index keeps one row, which is all we need
                log.debug("IdP grant of {} not recorded twice: {}", username, e.toString());
            }
        } else if (!assigned && existing.isPresent()) {
            dataManager.remove(existing.get());
            log.info("Personal API tokens: identity provider no longer assigns the role to {}", username);
        }
    }

    /**
     * Every grant, for the administration screen.
     *
     * @return grants, newest first
     * @throws AccessDeniedException without {@link BillingAdministrationContext}
     */
    public List<PersonalTokenGrant> loadForAdministration() {
        requireAdministration();
        return dataManager.load(PersonalTokenGrant.class)
                .query("select g from aibilly_PersonalTokenGrant g order by g.createdDate desc")
                .list();
    }

    /**
     * Users known to the application's {@link UserRepository} who have no administrator grant yet
     * — the candidates the administration screen offers.
     *
     * @return users, by display name
     * @throws AccessDeniedException without {@link BillingAdministrationContext}
     */
    public List<GrantCandidate> loadGrantCandidates() {
        requireAdministration();
        Set<String> granted = dataManager.load(PersonalTokenGrant.class)
                .query("select g from aibilly_PersonalTokenGrant g where g.source = :source")
                .parameter("source", PersonalTokenGrantSource.ADMIN.getId())
                .list().stream().map(PersonalTokenGrant::getUsername).collect(Collectors.toSet());
        return knownUsers().stream()
                .filter(u -> !granted.contains(u.username()))
                .sorted((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.displayName(), b.displayName()))
                .toList();
    }

    /**
     * Display names of the users the {@link UserRepository} knows, for showing grants by person
     * rather than by username.
     *
     * @return username to display name
     * @throws AccessDeniedException without {@link BillingAdministrationContext}
     */
    public Map<String, String> userDisplayNames() {
        requireAdministration();
        return knownUsers().stream()
                .collect(Collectors.toMap(GrantCandidate::username, GrantCandidate::displayName, (x, y) -> x));
    }

    /**
     * An administrator grants a user personal API tokens. Idempotent: an existing grant is kept
     * (its note updated when one is given).
     *
     * @param username a user known to the {@link UserRepository}
     * @param note     why, optional (trimmed, at most {@value #MAX_NOTE_LENGTH} chars)
     * @return the grant
     * @throws AccessDeniedException    without {@link BillingAdministrationContext}
     * @throws IllegalArgumentException for an unknown user or a too long note
     */
    public PersonalTokenGrant grant(String username, @Nullable String note) {
        requireAdministration();
        String trimmedNote = note == null || note.isBlank() ? null : note.trim();
        if (trimmedNote != null && trimmedNote.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException("Note must be at most " + MAX_NOTE_LENGTH + " characters");
        }
        if (!userExists(username)) {
            throw new IllegalArgumentException("Unknown user: " + username);
        }
        PersonalTokenGrant grant = find(username, PersonalTokenGrantSource.ADMIN).orElseGet(() -> {
            PersonalTokenGrant created = dataManager.create(PersonalTokenGrant.class);
            created.setUsername(username);
            created.setSource(PersonalTokenGrantSource.ADMIN);
            return created;
        });
        if (trimmedNote != null || grant.getNote() == null) {
            grant.setNote(trimmedNote);
        }
        PersonalTokenGrant saved = dataManager.save(grant);
        log.info("Personal API tokens granted to {} by {}", username, currentAuthentication.getUser().getUsername());
        return saved;
    }

    /**
     * An administrator withdraws their grant. The user's tokens stop on their next request
     * unless the identity provider still assigns the role.
     *
     * @param grantId an {@link PersonalTokenGrantSource#ADMIN ADMIN} grant
     * @throws AccessDeniedException    without {@link BillingAdministrationContext}
     * @throws IllegalArgumentException for an unknown grant, or an IDP grant (withdrawn in the
     *                                  identity provider, not here)
     */
    public void withdraw(UUID grantId) {
        requireAdministration();
        PersonalTokenGrant grant = dataManager.load(PersonalTokenGrant.class).id(grantId).optional()
                .orElseThrow(() -> new IllegalArgumentException("Unknown grant " + grantId));
        if (grant.getSource() != PersonalTokenGrantSource.ADMIN) {
            throw new IllegalArgumentException("Only an administrator's grant can be withdrawn here");
        }
        dataManager.remove(grant);
        log.info("Personal API tokens withdrawn from {} by {}", grant.getUsername(),
                currentAuthentication.getUser().getUsername());
    }

    private Optional<PersonalTokenGrant> find(String username, PersonalTokenGrantSource source) {
        return dataManager.load(PersonalTokenGrant.class)
                .query("select g from aibilly_PersonalTokenGrant g where g.username = :username and g.source = :source")
                .parameter("username", username)
                .parameter("source", source.getId())
                .optional();
    }

    private List<GrantCandidate> knownUsers() {
        return userRepository.getByUsernameLike("").stream()
                .filter(u -> !isSystemOrAnonymous(u))
                .map(u -> new GrantCandidate(u.getUsername(), displayName(u)))
                .toList();
    }

    private boolean isSystemOrAnonymous(UserDetails user) {
        String name = user.getUsername();
        return name.equals(userRepository.getSystemUser().getUsername())
                || name.equals(userRepository.getAnonymousUser().getUsername());
    }

    private String displayName(UserDetails user) {
        if (EntityValues.isEntity(user)) {
            String instanceName = metadataTools.getInstanceName(user);
            if (!instanceName.isBlank()) {
                return instanceName;
            }
        }
        return user.getUsername();
    }

    private boolean userExists(String username) {
        try {
            return userRepository.loadUserByUsername(username) != null;
        } catch (UsernameNotFoundException e) {
            return false;
        }
    }

    private void requireAdministration() {
        BillingAdministrationContext context = new BillingAdministrationContext();
        accessManager.applyRegisteredConstraints(context);
        if (!context.isPermitted()) {
            throw new AccessDeniedException("specific", BillingAdministrationContext.NAME);
        }
    }
}
