package com.ainexus.gateway.annual;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record AnnualReport(int year, LocalDateTime generatedAt, String timezone, LocalDateTime coverageStart,
        LocalDateTime coverageEnd, Profile account, boolean hasActivity, String heightMetric, City city,
        Summary summary, Milestones milestones, List<Hour> hourly, List<Model> topModels,
        List<Family> families, List<Day> daily, List<Month> monthly, List<Month> monthlyFull,
        List<Weekday> weekdays, Rhythm rhythm, Moments moments, Speed speed, Conversions conversions,
        Evolution evolution, Arsenal arsenal, List<Radar> radar, List<Badge> badges) {
    public record Weekday(int dayOfWeek, String label, long requests, long totalTokens) {}
    public record Rhythm(long weekdayRequests, long weekendRequests, double weekendRatio,
                         String rhythmTag, String rhythmSummary) {}
    public record Moment(LocalDate date, String time, LocalDateTime dateTime, String model, long totalTokens) {}
    public record LatencyMoment(LocalDate date, String time, LocalDateTime dateTime, String model,
                                long totalTokens, long latencyMs) {}
    public record Moments(Moment latestNightCall, Moment earliestMorningCall, Moment maxTokenRequest,
                          LatencyMoment longestLatencyRequest) {}
    public record Speed(long totalLatencyMs, long totalThinkMinutes, double totalThinkHours, Long fastestFirstTokenMs,
                        Long p50LatencyMs, Long p95LatencyMs, long errorRequests, int bestZeroErrorStreakDays) {}
    public record Conversions(long estimatedChars, double threeBodyBooks, long codeLines, double outputInputRatio,
                              long avgTokensPerRequest, String dialogStyle, String dialogStyleDesc) {}
    public record Evolution(String earlyPeriodLabel, String earlyTopModel, String latePeriodLabel, String lateTopModel,
                            boolean shifted, String peakMonth, long peakMonthTokens, long peakMonthRequests) {}
    public record Arsenal(List<ApiKey> topApiKeys, List<ApiType> apiTypes) {}
    public record ApiKey(String name, long requests, double requestShare, long totalTokens) {}
    public record ApiType(String apiType, String label, long requests, double requestShare) {}
    public record Radar(String key, String label, int score) {}
    public record Badge(String id, String name, String icon, boolean unlocked, String metricText, String condition) {}
    public record Profile(long id, String username, LocalDateTime createdAt, long companionDays,
                          int authorizedModelCount, @JsonProperty("isSponsor") boolean isSponsor) {}
    public record City(String themeKey, String cityName, String cityEnglish, String dominantFamily,
                       String dominantFamilyLabel, String personaTitle, String personaTagline, String personaReason) {}
    public record Summary(long totalTokens, long inputTokens, long outputTokens, long cacheTokens, double cacheHitRate,
                          long totalRequests, long successRequests, double successRate, int distinctModelCount,
                          int activeDays, int activeHours, int longestStreakDays, LocalDate longestStreakStart,
                          LocalDate longestStreakEnd, double streamRatio, Long avgFirstTokenMs, Long avgLatencyMs,
                          double sitePercentile, int siteActiveUsers) {}
    public record Milestones(LocalDate firstActiveDate, LocalDateTime firstActiveTime, String firstActiveModel,
                             LocalDate lastActiveDate, LocalDateTime lastActiveTime, Peak peakDay,
                             Integer peakHour, long peakHourRequests, double lateNightRatio) {}
    public record Peak(LocalDate date, long totalTokens, long requests, String topModel, double cacheHitRate) {}
    public record Hour(int hour, long requests, long totalTokens) {}
    public record Model(String model, String family, String themeKey, long requests, double requestShare,
                        long totalTokens, double tokenShare, long cacheTokens) {}
    public record Family(String family, String themeKey, long requests, double requestShare, long totalTokens) {}
    public record Day(LocalDate date, long totalTokens, long inputTokens, long outputTokens, long cacheTokens,
                      double cacheHitRate, long requests, String topModel, String topFamily, String themeKey) {}
    public record Month(String month, int activeDays, long totalTokens, long requests) {}
}
