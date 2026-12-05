package io.jmix.aibilly.billing;

import io.jmix.aibilly.service.BillingPeriod;
import io.jmix.aibilly.service.BillingPricing;
import io.jmix.aibilly.service.QuotaStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Quota arithmetic, the UTC billing month and the cost estimate — the pure parts of the quota
 * check.
 */
class QuotaStatusTest {

    @Test
    void zeroQuotaIsUnlimited() {
        QuotaStatus status = new QuotaStatus(5_000_000L, 0L);

        assertThat(status.limited()).isFalse();
        assertThat(status.exhausted()).isFalse();
        assertThat(status.remaining()).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void exhaustedOnceUsageReachesTheQuota() {
        assertThat(new QuotaStatus(999L, 1000L).exhausted()).isFalse();
        assertThat(new QuotaStatus(999L, 1000L).remaining()).isEqualTo(1L);
        assertThat(new QuotaStatus(1000L, 1000L).exhausted()).isTrue();
        assertThat(new QuotaStatus(1500L, 1000L).exhausted()).isTrue();
        assertThat(new QuotaStatus(1500L, 1000L).remaining()).isZero();
    }

    @Test
    void billingMonthIsAHalfOpenUtcRange() {
        BillingPeriod period = BillingPeriod.of(YearMonth.of(2026, 2));

        assertThat(period.from()).isEqualTo(OffsetDateTime.of(2026, 2, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(period.to()).isEqualTo(OffsetDateTime.of(2026, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void costIsPerMillionTokensRoundedToFourDecimals() {
        BillingPricing pricing = new BillingPricing(new BigDecimal("0.50"), new BigDecimal("1.50"), "USD", 0L);

        assertThat(pricing.cost(2_000_000L, 1_000_000L)).isEqualByComparingTo("2.5");
        assertThat(pricing.cost(1L, 0L)).isEqualByComparingTo("0.0000"); // 0.0000005 rounds to 0
        assertThat(pricing.cost(1234L, 56L)).isEqualByComparingTo("0.0007"); // 0.000617 + 0.000084
    }
}
