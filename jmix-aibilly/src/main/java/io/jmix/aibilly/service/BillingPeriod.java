package io.jmix.aibilly.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;

/**
 * A billing month: a calendar month cut at UTC midnight, as the half-open instant range
 * {@code [from, to)}. Quotas and the cabinet's figures are all per such month.
 *
 * @param month the calendar month
 * @param from  first instant of the month (inclusive)
 * @param to    first instant of the next month (exclusive)
 */
public record BillingPeriod(YearMonth month, OffsetDateTime from, OffsetDateTime to) {

    /**
     * The zone billing months are cut in.
     */
    public static final ZoneOffset ZONE = ZoneOffset.UTC;

    /**
     * @param month the calendar month
     * @return the period covering it
     */
    public static BillingPeriod of(YearMonth month) {
        return new BillingPeriod(month,
                month.atDay(1).atStartOfDay().atOffset(ZONE),
                month.plusMonths(1).atDay(1).atStartOfDay().atOffset(ZONE));
    }

    /**
     * @param clock the clock to read
     * @return the period containing the clock's current instant
     */
    public static BillingPeriod current(Clock clock) {
        return of(YearMonth.now(clock.withZone(ZONE)));
    }
}
