package com.ainexus.gateway.service;

import com.ainexus.gateway.mapper.RequestAuditLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Produces GitHub-style calendar data from the immutable request audit trail. */
@Service
@RequiredArgsConstructor
public class DailyTokenActivityService {
    private final RequestAuditLogMapper auditMapper;

    public Activity activity(Filter filter, LocalDate endDate) {
        LocalDate end = endDate == null ? LocalDate.now() : endDate;
        return activity(filter, end.minusDays(363), end);
    }

    public Activity activity(Filter filter, LocalDate startDate, LocalDate endDate) {
        LocalDate start = startDate == null ? LocalDate.now().minusDays(363) : startDate;
        LocalDate end = endDate == null ? LocalDate.now() : endDate;
        return activityBetween(filter, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
    }

    public Activity activityBetween(Filter filter, LocalDateTime start, LocalDateTime end) {
        List<Day> days = auditMapper.dailyTokenActivity(filter.accountId(), filter.username(), filter.appName(),
                        filter.requestModel(), filter.provider(), filter.apiType(), start, end).stream()
                .map(row -> new Day(row.day().toString(), row.totalTokens(), row.requests()))
                .toList();
        long totalTokens = days.stream().mapToLong(Day::totalTokens).sum();
        long totalRequests = days.stream().mapToLong(Day::requests).sum();
        LocalDate lastDay = end.isAfter(start) ? end.minusNanos(1).toLocalDate() : start.toLocalDate();
        return new Activity(start.toLocalDate().toString(), lastDay.toString(), totalTokens, totalRequests, days.size(), days);
    }

    public record Filter(Long accountId, String username, String appName, String requestModel, String provider, String apiType) {
        public static Filter account(Long accountId, String appName, String requestModel) {
            return new Filter(accountId, null, appName, requestModel, null, null);
        }
        public static Filter admin(String username, String provider, String apiType) {
            return new Filter(null, username, null, null, provider, apiType);
        }
    }
    public record Activity(String startDate, String endDate, long totalTokens, long totalRequests,
                           int activeDays, List<Day> days) { }
    public record Day(String date, long totalTokens, long requests) { }
}
