package io.jmix.aibilly.billing;

import io.jmix.aibilly.proxy.ProxyConcurrencyLimiter;
import io.jmix.aibilly.proxy.ProxyConcurrencyLimiter.Rejection;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Per-user and global in-flight limits: refusal at the limit, 0 = unlimited, idempotent release.
 */
class ProxyConcurrencyLimiterTest {

    @Test
    void perUserLimitRefusesTheSecondRequestOfTheSameUser() {
        ProxyConcurrencyLimiter limiter = new ProxyConcurrencyLimiter();

        ProxyConcurrencyLimiter.Attempt first = limiter.tryAcquire("alice", 1, 2);
        ProxyConcurrencyLimiter.Attempt second = limiter.tryAcquire("alice", 1, 2);

        assertThat(first.permit()).isNotNull();
        assertThat(second.permit()).isNull();
        assertThat(second.rejection()).isEqualTo(Rejection.USER);

        first.permit().release();
        first.permit().release(); // idempotent
        assertThat(limiter.inFlight("alice")).isZero();
        assertThat(limiter.inFlight()).isZero();
        assertThat(limiter.tryAcquire("alice", 1, 2).permit()).isNotNull();
    }

    @Test
    void globalLimitRefusesAThirdUser() {
        ProxyConcurrencyLimiter limiter = new ProxyConcurrencyLimiter();
        assertThat(limiter.tryAcquire("a", 1, 2).permit()).isNotNull();
        ProxyConcurrencyLimiter.Attempt b = limiter.tryAcquire("b", 1, 2);
        assertThat(b.permit()).isNotNull();

        ProxyConcurrencyLimiter.Attempt c = limiter.tryAcquire("c", 1, 2);
        assertThat(c.rejection()).isEqualTo(Rejection.GLOBAL);

        b.permit().release();
        assertThat(limiter.tryAcquire("c", 1, 2).permit()).isNotNull();
    }

    @Test
    void zeroMeansUnlimited() {
        ProxyConcurrencyLimiter limiter = new ProxyConcurrencyLimiter();
        for (int i = 0; i < 50; i++) {
            assertThat(limiter.tryAcquire("alice", 0, 0).permit()).isNotNull();
        }
        assertThat(limiter.inFlight("alice")).isEqualTo(50);
    }
}
