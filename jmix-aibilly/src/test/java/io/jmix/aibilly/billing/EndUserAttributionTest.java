package io.jmix.aibilly.billing;

import io.jmix.aibilly.AibillyProperties;
import io.jmix.aibilly.proxy.ProxyRequestBody;
import io.jmix.aibilly.service.ApiTokenIdentity;
import io.jmix.aibilly.service.ProxyLimits;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-user attribution of application requests and the application concurrency default, without
 * a Spring context.
 */
class EndUserAttributionTest {

    private static byte[] json(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static ApiTokenIdentity application(Integer ownLimit) {
        return ApiTokenIdentity.ofApplication(UUID.randomUUID(), UUID.randomUUID(), "crm", ownLimit, "jai_app_abc", null);
    }

    private static ApiTokenIdentity user() {
        return ApiTokenIdentity.ofUser(UUID.randomUUID(), "alice", "jai_abc", null);
    }

    @Test
    void bodyGivesOpenAiUserThenAnthropicMetadata() {
        assertThat(ProxyRequestBody.endUser(json("{\"model\":\"m\",\"user\":\"u-1\"}"))).isEqualTo("u-1");
        assertThat(ProxyRequestBody.endUser(json("{\"metadata\":{\"user_id\":\"u-2\"}}"))).isEqualTo("u-2");
        assertThat(ProxyRequestBody.endUser(json("{\"user\":\"u-1\",\"metadata\":{\"user_id\":\"u-2\"}}")))
                .isEqualTo("u-1");
        assertThat(ProxyRequestBody.endUser(json("{\"user\":42}"))).isNull();
        assertThat(ProxyRequestBody.endUser(json("{\"model\":\"m\"}"))).isNull();
        assertThat(ProxyRequestBody.endUser(json("not json"))).isNull();
        assertThat(ProxyRequestBody.endUser(new byte[0])).isNull();
    }

    @Test
    void valuesAreTrimmedCappedAndBlankMeansNone() {
        assertThat(ApiTokenIdentity.normalizeEndUser("  alice  ")).isEqualTo("alice");
        assertThat(ApiTokenIdentity.normalizeEndUser("   ")).isNull();
        assertThat(ApiTokenIdentity.normalizeEndUser(null)).isNull();
        assertThat(ApiTokenIdentity.normalizeEndUser("x".repeat(1000))).hasSize(ApiTokenIdentity.END_USER_MAX_LENGTH);
    }

    @Test
    void onlyApplicationsCarryAnEndUser() {
        assertThat(application(null).withEndUser(" bob ").endUser()).isEqualTo("bob");
        assertThat(application(null).withEndUser("").endUser()).isNull();
        assertThat(user().withEndUser("bob").endUser()).isNull();
    }

    @Test
    void applicationsHaveTheirOwnConcurrencyDefault() {
        ProxyLimits limits = ProxyLimits.DEFAULTS;
        assertThat(limits.maxConcurrentPerSubject()).isEqualTo(1);
        assertThat(limits.maxConcurrentPerApplication()).isEqualTo(4);
        assertThat(limits.concurrencyLimitFor(user())).isEqualTo(1);
        assertThat(limits.concurrencyLimitFor(application(null))).isEqualTo(4);
        assertThat(limits.concurrencyLimitFor(application(10))).isEqualTo(10);
        assertThat(limits.concurrencyLimitFor(application(0))).isZero();
        // the global limit must not undercut the application default
        assertThat(limits.maxConcurrentGlobal()).isGreaterThanOrEqualTo(limits.maxConcurrentPerApplication());
    }

    @Test
    void endUserHeaderNameIsConfigurable() {
        assertThat(new AibillyProperties.Proxy("/v1", org.springframework.util.unit.DataSize.ofMegabytes(1), "",
                AibillyProperties.Proxy.DEFAULT_END_USER_HEADER).getEndUserHeader()).isEqualTo("X-Aibilly-End-User");
        assertThat(new AibillyProperties.Proxy("/v1", org.springframework.util.unit.DataSize.ofMegabytes(1), "",
                " X-Customer ").getEndUserHeader()).isEqualTo("X-Customer");
    }
}
