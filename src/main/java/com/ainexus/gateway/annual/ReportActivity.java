package com.ainexus.gateway.annual;

import com.ainexus.gateway.mapper.AnnualReportMapper.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import static com.ainexus.gateway.annual.AnnualReport.*;
import static com.ainexus.gateway.annual.AnnualReportService.*;

final class ReportActivity {
    private final Totals all = new Totals();
    private final Map<String, ModelTotals> models = new TreeMap<>();
    private final Map<Theme, Totals> families = new EnumMap<>(Theme.class);
    private final List<Day> daily = new ArrayList<>();
    private final List<Month> monthly = new ArrayList<>();
    private Slice first;
    private LocalDateTime last;
    private Peak peak;
    private int longest;
    private int bestClean;
    private final Evolution evolution;
    private LocalDate streakStart, streakEnd;

    private static double percent(long part, double base) {
        return base == 0 ? 0 : Math.round(part * 10000.0 / base) / 100.0;
    }

    private static class Totals {
        long requests, tokens, input, output, cache;
        void add(Slice row) {
            requests += row.requests();
            tokens += row.tokens();
            input += row.input();
            output += row.output();
            cache += row.cache();
        }
        double hitRate() { return percent(cache, (double) input + cache); }
    }

    private static class ModelTotals extends Totals {
        final Map<Theme, Long> counts = new EnumMap<>(Theme.class);
        void add(Slice row, Theme theme) {
            super.add(row);
            counts.merge(theme, row.requests(), Long::sum);
        }
        Theme theme() {
            return counts.entrySet().stream().min(Map.Entry.<Theme, Long>comparingByValue().reversed()
                    .thenComparing(e -> e.getKey().name())).orElseThrow().getKey();
        }
    }

    // Request leaders break ties by tokens, then model name or theme key ascending.
    private static final Comparator<Totals> ORDER = Comparator.comparingLong((Totals t) -> t.requests)
            .thenComparingLong(t -> t.tokens).reversed();
    private static final Comparator<Map.Entry<String, ModelTotals>> MODEL_ORDER =
            Map.Entry.<String, ModelTotals>comparingByValue(ORDER).thenComparing(Map.Entry::getKey);

    ReportActivity(List<Slice> rows) {
        Map<LocalDate, List<Slice>> dates = new TreeMap<>();
        for (Slice row : rows) {
            dates.computeIfAbsent(row.date(), d -> new ArrayList<>()).add(row);
            if (first == null || row.first().isBefore(first.first()) || (row.first().equals(first.first())
                    && row.model().compareTo(first.model()) < 0)) first = row;
            if (last == null || row.last().isAfter(last)) last = row.last();
        }
        dates.forEach(this::addDay);
        int run = 0, clean = 0;
        LocalDate previous = null;
        Map<YearMonth, List<Day>> months = new TreeMap<>();
        for (Day d : daily) {
            run = previous != null && previous.plusDays(1).equals(d.date()) ? run + 1 : 1;
            clean = dates.get(d.date()).stream().anyMatch(s -> s.errors() > 0) ? 0 : run == 1 ? 1 : clean + 1;
            bestClean = Math.max(bestClean, clean);
            previous = d.date();
            if (run > longest) {
                longest = run;
                streakStart = previous.minusDays(run - 1);
                streakEnd = previous;
            }
            months.computeIfAbsent(YearMonth.from(previous), m -> new ArrayList<>()).add(d);
        }
        months.forEach((month, days) -> monthly.add(new Month(month.toString(), days.size(),
                days.stream().mapToLong(Day::totalTokens).sum(), days.stream().mapToLong(Day::requests).sum())));
        evolution = evolution(rows, new ArrayList<>(months.keySet()));
    }

    private Evolution evolution(List<Slice> rows, List<YearMonth> months) {
        // The earlier period owns the middle active month or day, including a lone active day.
        LocalDate split = months.size() > 1 ? months.get((months.size() - 1) / 2).atEndOfMonth()
                : daily.isEmpty() ? null : daily.get((daily.size() - 1) / 2).date();
        Map<String, ModelTotals> early = new HashMap<>(), late = new HashMap<>();
        for (Slice row : rows) {
            var period = row.date().isAfter(split) ? late : early;
            period.computeIfAbsent(row.model(), k -> new ModelTotals()).add(row);
        }
        String a = early.entrySet().stream().min(MODEL_ORDER).map(Map.Entry::getKey).orElse(null);
        String b = late.entrySet().stream().min(MODEL_ORDER).map(Map.Entry::getKey).orElse(null);
        Month best = monthly.stream().min(Comparator.<Month>comparingLong(all.tokens > 0 ? Month::totalTokens : Month::requests)
                .reversed().thenComparing(Month::month)).orElse(new Month(null, 0, 0, 0));
        return new Evolution("初段", a, "近期", b, a != null && b != null && !a.equals(b),
                best.month(), best.totalTokens(), best.requests());
    }

    private void addDay(LocalDate date, List<Slice> rows) {
        Map<String, ModelTotals> byModel = new TreeMap<>();
        Totals day = new Totals();
        for (Slice row : rows) {
            Theme theme = Theme.classify(row.model(), row.provider());
            all.add(row);
            day.add(row);
            models.computeIfAbsent(row.model(), k -> new ModelTotals()).add(row, theme);
            byModel.computeIfAbsent(row.model(), k -> new ModelTotals()).add(row, theme);
            families.computeIfAbsent(theme, k -> new Totals()).add(row);
        }
        var top = byModel.entrySet().stream().min(MODEL_ORDER).orElseThrow();
        Theme theme = top.getValue().theme();
        daily.add(new Day(date, day.tokens, day.input, day.output, day.cache, day.hitRate(), day.requests,
                top.getKey(), theme.family, theme.name()));
        if (peak == null || day.tokens > peak.totalTokens() || (day.tokens == peak.totalTokens() && day.requests > peak.requests())) {
            peak = new Peak(date, day.tokens, day.requests, top.getKey(), day.hitRate());
        }
    }

    AnnualReport build(LocalDateTime now, LocalDateTime through, Profile profile, List<HourRow> hours, Stats stats,
                       Ranks ranks, ReportDetails details) {
        Hour[] hourly = new Hour[24];
        Arrays.setAll(hourly, h -> new Hour(h, 0, 0));
        int activeHours = 0;
        long night = 0;
        for (HourRow h : hours) {
            hourly[h.hour()] = new Hour(h.hour(), h.requests(), h.tokens());
            activeHours += h.activeDays();
            if (h.hour() == 23 || h.hour() <= 4) night += h.requests();
        }
        Hour busiest = hourly[0];
        for (Hour h : hourly) if (h.requests() > busiest.requests()) busiest = h;
        boolean active = all.requests > 0;
        Summary summary = new Summary(all.tokens, all.input, all.output, all.cache, all.hitRate(), all.requests,
                stats.successes(), percent(stats.successes(), all.requests), models.size(), daily.size(), activeHours,
                longest, streakStart, streakEnd, percent(stats.streams(), all.requests), stats.firstMs(), stats.latencyMs(),
                ranks.percentile(all.tokens, all.requests), ranks.values().length);
        Milestones milestones = new Milestones(active ? first.date() : null, active ? first.first() : null,
                active ? first.model() : null, active ? last.toLocalDate() : null, last, peak,
                active ? busiest.hour() : null, busiest.requests(), percent(night, all.requests));
        List<Model> top = models.entrySet().stream().sorted(MODEL_ORDER).map(e -> {
            ModelTotals m = e.getValue();
            Theme theme = m.theme();
            return new Model(e.getKey(), theme.family, theme.name(), m.requests, percent(m.requests, all.requests),
                    m.tokens, percent(m.tokens, all.tokens), m.cache);
        }).toList();
        List<Family> groups = families.entrySet().stream().sorted(Map.Entry.<Theme, Totals>comparingByValue(ORDER)
                .thenComparing(e -> e.getKey().name())).map(e -> {
            Totals t = e.getValue();
            return new Family(e.getKey().family, e.getKey().name(), t.requests, percent(t.requests, all.requests), t.tokens);
        }).toList();
        Theme dominant = active ? Theme.valueOf(groups.getFirst().themeKey()) : Theme.qwen;
        List<Weekday> weekdays = ReportInsights.weekdays(daily);
        Rhythm rhythm = ReportInsights.rhythm(weekdays, all.requests);
        Speed speed = details.speed(stats, all.requests, bestClean);
        return new AnnualReport(2026, now, ZONE.getId(), START, through, profile, active,
                !active ? "none" : all.tokens == 0 ? "requests" : "tokens", dominant.describe(summary, milestones.lateNightRatio()),
                summary, milestones, List.of(hourly), top, groups, List.copyOf(daily), List.copyOf(monthly),
                ReportInsights.fullYear(monthly), weekdays, rhythm, details.moments(), speed,
                ReportInsights.conversions(summary), evolution, details.arsenal(all.requests),
                ReportInsights.radar(summary, milestones.lateNightRatio()),
                ReportInsights.badges(summary, details.moments(), speed, rhythm, profile.isSponsor()));
    }
}
