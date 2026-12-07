package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.ApiQuotaOverride;
import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.ApiUsageRecord;
import io.jmix.aibilly.entity.PersonalTokenGrant;
import io.jmix.aibilly.entity.UpstreamAccess;
import io.jmix.core.DataManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes everything the gateway stores about one user — for the host application to call when it
 * deletes a user account, so no billing data outlives its owner. Rows are located by
 * {@code username} (the add-on never references the application's user entity).
 * <p>
 * Removed, in foreign-key order: the user's usage records (they reference the tokens), personal
 * API tokens, upstream access rules, quota override and personal-token grants. Application tokens
 * and the usage of applications are not the user's and stay; usage rows that only name the user as
 * an application's {@code endUser} stay too, as the application's history.
 * <p>
 * Runs with the caller's permissions ({@link DataManager}): call it as a user who may delete
 * billing data (e.g. with the {@code aibilly-admin} role) or inside a system authentication.
 */
@Component("aibilly_BillingUserDataService")
public class BillingUserDataService {

    private final DataManager dataManager;

    public BillingUserDataService(DataManager dataManager) {
        this.dataManager = dataManager;
    }

    /**
     * Deletes the user's gateway data (hard delete).
     *
     * @param username the user whose data is removed
     */
    @Transactional
    public void deleteDataOwnedBy(String username) {
        remove(ApiUsageRecord.class, "select u from aibilly_ApiUsageRecord u where u.username = :username", username);
        remove(ApiToken.class, "select t from aibilly_ApiToken t where t.username = :username", username);
        remove(UpstreamAccess.class, "select a from aibilly_UpstreamAccess a where a.username = :username", username);
        remove(ApiQuotaOverride.class, "select q from aibilly_ApiQuotaOverride q where q.username = :username", username);
        remove(PersonalTokenGrant.class, "select g from aibilly_PersonalTokenGrant g where g.username = :username", username);
    }

    private <E> void remove(Class<E> entityClass, String query, String username) {
        dataManager.remove(dataManager.load(entityClass)
                .query(query)
                .parameter("username", username)
                .list()
                .toArray());
    }
}
