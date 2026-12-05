package io.jmix.aibilly.security;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.ApiUsageRecord;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.aibilly.security.role.AibillyAdminRole;
import io.jmix.aibilly.security.role.PersonalApiTokenRole;
import io.jmix.aibilly.test_support.AuthenticatedAsSystem;
import io.jmix.core.Metadata;
import io.jmix.security.model.ResourcePolicy;
import io.jmix.security.model.ResourcePolicyType;
import io.jmix.security.role.ResourceRoleRepository;
import io.jmix.security.role.RowLevelRoleRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Collection;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The add-on's roles: the personal cabinet role opens the two cabinet views and an owner-safe,
 * read-only token list, nothing administrative; the administrator role opens every admin view,
 * every add-on entity and the administration context. Both have row-level stubs.
 */
@SpringBootTest
@ExtendWith(AuthenticatedAsSystem.class)
class AibillyRolePolicyTest {

    @Autowired
    ResourceRoleRepository resourceRoleRepository;
    @Autowired
    RowLevelRoleRepository rowLevelRoleRepository;
    @Autowired
    Metadata metadata;

    private Collection<ResourcePolicy> policies(String code) {
        return resourceRoleRepository.getRoleByCode(code).getAllResourcePolicies();
    }

    @Test
    void personalTokenRoleGrantsTheCabinetAndAnOwnerSafeReadOnly() {
        String token = metadata.getClass(ApiToken.class).getName();
        Collection<ResourcePolicy> policies = policies(PersonalApiTokenRole.CODE);

        assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.SCREEN)
                && p.getResource().equals("aibilly_ApiTokenListView"));
        assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.SCREEN)
                && p.getResource().equals("aibilly_ApiUsageView"));
        assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.MENU)
                && p.getResource().equals("aibilly_ApiTokenListView"));
        assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.ENTITY)
                && p.getResource().equals(token) && p.getAction().equals("read"));
        assertThat(policies).noneMatch(p -> p.getType().equals(ResourcePolicyType.ENTITY)
                && p.getResource().equals(token) && !p.getAction().equals("read"));
        assertThat(policies).noneMatch(p -> p.getResource().equals(token + ".username")
                || p.getResource().equals(token + ".tokenHash")
                || p.getResource().equals(token + ".application"));
        assertThat(policies).noneMatch(p -> p.getResource().equals(metadata.getClass(ApiUsageRecord.class).getName()));
        assertThat(policies).noneMatch(p -> p.getResource().equals(metadata.getClass(BillingApplication.class).getName()));
        assertThat(policies).noneMatch(p -> p.getResource().equals(BillingAdministrationContext.NAME));
        assertThat(policies).noneMatch(p -> p.getType().equals(ResourcePolicyType.SCREEN)
                && (p.getResource().equals("aibilly_BillingAdminView")
                || p.getResource().equals("aibilly_BillingSettingsView")
                || p.getResource().equals("aibilly_GatewayAdminView")));
    }

    @Test
    void adminRoleGrantsAdministrationButNotTheCabinet() {
        Collection<ResourcePolicy> policies = policies(AibillyAdminRole.CODE);

        for (String view : new String[]{"aibilly_BillingAdminView", "aibilly_BillingSettingsView",
                "aibilly_GatewayAdminView", "aibilly_UpstreamProvider.detail"}) {
            assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.SCREEN)
                    && p.getResource().equals(view));
        }
        assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.SPECIFIC)
                && p.getResource().equals(BillingAdministrationContext.NAME));
        String provider = metadata.getClass(UpstreamProvider.class).getName();
        assertThat(policies).anyMatch(p -> p.getType().equals(ResourcePolicyType.ENTITY)
                && p.getResource().equals(provider) && p.getAction().equals("update"));
        assertThat(policies).noneMatch(p -> p.getType().equals(ResourcePolicyType.SCREEN)
                && p.getResource().equals("aibilly_ApiTokenListView"));
    }

    @Test
    void bothRolesHaveRowLevelStubs() {
        assertThat(rowLevelRoleRepository.findRoleByCode(PersonalApiTokenRole.CODE)).isNotNull();
        assertThat(rowLevelRoleRepository.findRoleByCode(AibillyAdminRole.CODE)).isNotNull();
    }
}
