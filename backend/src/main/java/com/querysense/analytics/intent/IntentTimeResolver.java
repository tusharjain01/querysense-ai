package com.querysense.analytics.intent;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

public final class IntentTimeResolver {
    private IntentTimeResolver() {}

    public static TimeRange resolve(String kind, String start, String endExclusive, Integer days, ZoneId zone,
                                    Instant receivedAt) {
        return resolve(kind, start, endExclusive, days, zone, receivedAt, Month.JANUARY);
    }

    public static TimeRange resolve(String kind, String start, String endExclusive, Integer days, ZoneId zone,
                                    Instant receivedAt, Month fiscalYearStartMonth) {
        try {
            return resolve(new IntentProposal.Period(IntentProposal.PeriodKind.valueOf(kind), start, endExclusive, days),
                    zone, receivedAt.atZone(zone).toLocalDate(), fiscalYearStartMonth);
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("Invalid time range");
        }
    }
    static TimeRange resolve(IntentProposal.Period period, ZoneId zone, LocalDate today) {
        return resolve(period, zone, today, Month.JANUARY);
    }

    static TimeRange resolve(IntentProposal.Period period, ZoneId zone, LocalDate today, Month fiscalYearStartMonth) {
        if (period == null) {
            return null;
        }
        require(period.kind() != null);
        if (period.kind() == IntentProposal.PeriodKind.ABSOLUTE) {
            require(period.days() == null && period.startDate() != null && period.endDateExclusive() != null);
            return range(LocalDate.parse(period.startDate()), LocalDate.parse(period.endDateExclusive()), zone);
        }
        require(period.startDate() == null && period.endDateExclusive() == null);
        if (period.kind() == IntentProposal.PeriodKind.LAST_N_DAYS) {
            require(period.days() != null && period.days() > 0 && period.days() <= 366);
            return range(today.minusDays(period.days()), today, zone);
        }
        require(period.days() == null);
        var week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var month = today.withDayOfMonth(1);
        var quarter = month.minusMonths((month.getMonthValue() - 1) % 3);
        var year = today.withDayOfYear(1);
        return switch (period.kind()) {
            case TODAY -> range(today, today.plusDays(1), zone);
            case YESTERDAY -> range(today.minusDays(1), today, zone);
            case THIS_WEEK -> range(week, week.plusWeeks(1), zone);
            case LAST_WEEK -> range(week.minusWeeks(1), week, zone);
            case THIS_MONTH -> range(month, month.plusMonths(1), zone);
            case LAST_MONTH -> range(month.minusMonths(1), month, zone);
            case THIS_QUARTER -> range(quarter, quarter.plusMonths(3), zone);
            case LAST_QUARTER -> range(quarter.minusMonths(3), quarter, zone);
            case THIS_FISCAL_QUARTER, LAST_FISCAL_QUARTER -> {
                var fiscalQuarter = month.minusMonths(
                        Math.floorMod(month.getMonthValue() - fiscalYearStartMonth.getValue(), 3));
                yield period.kind() == IntentProposal.PeriodKind.THIS_FISCAL_QUARTER
                        ? range(fiscalQuarter, fiscalQuarter.plusMonths(3), zone)
                        : range(fiscalQuarter.minusMonths(3), fiscalQuarter, zone);
            }
            case THIS_YEAR -> range(year, year.plusYears(1), zone);
            case LAST_YEAR -> range(year.minusYears(1), year, zone);
            default -> throw new IllegalArgumentException("Invalid period kind");
        };
    }

    private static TimeRange range(LocalDate start, LocalDate end, ZoneId zone) {
        require(start.getYear() > 0 && end.getYear() <= 9999 && start.isBefore(end));
        return new TimeRange(start.atStartOfDay(zone).toInstant(), end.atStartOfDay(zone).toInstant());
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw new IllegalArgumentException("Invalid time range");
        }
    }
}
