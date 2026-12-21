package com.ainexus.gateway.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;

/** Audit window with an inclusive start and exclusive end. */
public record UsageTimeRange(LocalDateTime start, LocalDateTime end) {
    public static UsageTimeRange resolve(String range, LocalDate startDate, LocalDate endDate, LocalDateTime now) {
        return switch (range) {
            case "24h" -> new UsageTimeRange(now.minusHours(24), now);
            case "week" -> new UsageTimeRange(now.toLocalDate().with(java.time.DayOfWeek.MONDAY).atStartOfDay(), now);
            case "month" -> new UsageTimeRange(now.toLocalDate().with(TemporalAdjusters.firstDayOfMonth()).atStartOfDay(), now);
            case "30d" -> new UsageTimeRange(now.minusDays(30), now);
            case "custom" -> customTimeRange(startDate, endDate);
            case "today" -> new UsageTimeRange(now.toLocalDate().atStartOfDay(), now);
            default -> throw BizException.badRequest("invalid_usage_range", "range must be 24h, today, week, month, 30d or custom");
        };
    }

    private static UsageTimeRange customTimeRange(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || endDate.isBefore(startDate)) {
            throw BizException.badRequest("invalid_usage_date_range", "Custom range requires startDate and endDate, with endDate on or after startDate");
        }
        if (startDate.plusYears(2).isBefore(endDate)) {
            throw BizException.badRequest("invalid_usage_date_range", "Custom range cannot exceed two years");
        }
        return new UsageTimeRange(startDate.atStartOfDay(), endDate.plusDays(1).atStartOfDay());
    }
}
