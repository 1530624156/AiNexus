package com.ainexus.gateway.annual;

import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import static com.ainexus.gateway.annual.AnnualReport.*;

final class ReportInsights {
    private ReportInsights() {}

    static List<Month> fullYear(List<Month> active) {
        Month[] months = new Month[12];
        Arrays.setAll(months, i -> new Month(YearMonth.of(2026, i + 1).toString(), 0, 0, 0));
        for (Month m : active) months[YearMonth.parse(m.month()).getMonthValue() - 1] = m;
        return List.of(months);
    }

    static List<Weekday> weekdays(List<Day> daily) {
        long[] calls = new long[7], tokens = new long[7];
        for (Day d : daily) {
            int i = d.date().getDayOfWeek().getValue() - 1;
            calls[i] += d.requests();
            tokens[i] += d.totalTokens();
        }
        Weekday[] days = new Weekday[7];
        Arrays.setAll(days, i -> new Weekday(i + 1, "周" + "一二三四五六日".charAt(i), calls[i], tokens[i]));
        return List.of(days);
    }

    static Rhythm rhythm(List<Weekday> days, long total) {
        long weekend = days.get(5).requests() + days.get(6).requests();
        double ratio = ReportDetails.share(weekend, total);
        if (total == 0) return new Rhythm(0, 0, 0, "蓄势待发", "第一次对话将开启你的年度节奏。");
        if (ratio >= 35) return new Rhythm(total - weekend, weekend, ratio, "周末极客", "周末也有充足的探索热情。");
        if (ratio <= 15) return new Rhythm(total - weekend, weekend, ratio, "工作日战神", "你的对话主要集中在工作日。");
        return new Rhythm(total - weekend, weekend, ratio, "全天候行者", "从工作日到周末，你都在持续探索。");
    }

    static Conversions conversions(Summary s) {
        long chars = Math.round(s.outputTokens() * 0.6);
        double ratio = s.inputTokens() == 0 ? 0 : Math.round(s.outputTokens() * 100.0 / s.inputTokens()) / 100.0;
        long avg = s.totalRequests() == 0 ? 0 : Math.round((double) s.totalTokens() / s.totalRequests());
        String style, desc;
        if (s.totalRequests() == 0) {
            style = "初光探索者";
            desc = "等待第一场对话，发现你的协作方式。";
        } else if (s.totalTokens() == 0) {
            style = "敏捷调用者";
            desc = "已有调用记录，尚无 Token 用量。";
        } else if (ratio >= 0.45) {
            style = "高产创作引擎";
            desc = "相对于输入，你获得了丰富的输出。";
        } else if (ratio <= 0.15) {
            style = "长文洞察阅读者";
            desc = "你的对话以读取和提炼输入内容为主。";
        } else {
            style = "均衡协作者";
            desc = "你在提供素材和生成内容之间保持平衡。";
        }
        return new Conversions(chars, Math.round(chars / 88000.0) / 10.0,
                Math.round(s.outputTokens() / 12.0), ratio, avg, style, desc);
    }

    static List<Radar> radar(Summary s, double night) {
        double scale = s.totalTokens() > 0 ? 1.53 * Math.pow(Math.log10(s.totalTokens() + 1.0), 2)
                : 20 * Math.log10(s.totalRequests() + 1.0);
        double resilience = 60 * Math.min(1, s.activeDays() / 180.0) + 40 * Math.min(1, s.longestStreakDays() / 30.0);
        double speed = s.streamRatio() * 0.6 + (s.avgFirstTokenMs() == null ? 0
                : 40 * Math.max(0, 1 - s.avgFirstTokenMs() / 3000.0));
        return List.of(axis("scale", "算力规模", scale), axis("diversity", "探索广度", s.distinctModelCount() * 8.5),
                axis("cache", "缓存效率", s.cacheHitRate() * 1.4), axis("resilience", "活跃韧性", resilience),
                axis("night", "深夜灵感", night * 2.8), axis("speed", "极速偏好", speed));
    }

    private static Radar axis(String key, String label, double value) {
        return new Radar(key, label, (int) Math.clamp(Math.round(value), 0, 100));
    }

    static List<Badge> badges(Summary s, Moments moments, Speed speed, Rhythm rhythm, boolean sponsor) {
        boolean active = s.totalRequests() > 0;
        Moment dawn = moments.earliestMorningCall(), night = moments.latestNightCall();
        Long fastest = speed.fastestFirstTokenMs();
        LatencyMoment slow = moments.longestLatencyRequest();
        return List.of(
                new Badge("dawn_awakener", "破晓唤醒者", "sunrise", active && dawn != null && dawn.dateTime().getHour() <= 7,
                        dawn == null ? "暂无清晨对话" : "最早 " + dawn.time() + " 开工", "05:00–07:59 发起过对话"),
                new Badge("midnight_keeper", "午夜守灯人", "moon", active && night != null,
                        night == null ? "暂无深夜对话" : "最晚 " + night.time() + " 仍在对话", "00:00–04:59 深夜仍在对话"),
                new Badge("cache_alchemist", "缓存炼金师", "sparkles",
                        active && s.cacheHitRate() >= 40 && s.cacheTokens() >= 100000,
                        "命中率 " + s.cacheHitRate() + "%，节省 " + s.cacheTokens() + " Token", "缓存命中率 ≥ 40% 且节省 ≥ 10 万 Token"),
                new Badge("star_collector", "群星收藏家", "orbit", active && s.distinctModelCount() >= 5,
                        "体验 " + s.distinctModelCount() + " 款模型", "2026 年体验 ≥ 5 款不同模型"),
                new Badge("hundred_million_club", "亿级算力", "zap", active && s.totalTokens() >= 100000000L,
                        "累计 " + s.totalTokens() + " Token", "年度总 Token 突破 1 亿"),
                new Badge("eternal_flame", "不熄火种", "flame", active && s.longestStreakDays() >= 7,
                        "最长连续活跃 " + s.longestStreakDays() + " 天", "最长连续活跃 ≥ 7 天"),
                new Badge("flash_geek", "闪电极客", "bolt", active && fastest != null && fastest <= 300,
                        fastest == null ? "暂无首字耗时" : "最快首字 " + fastest + "ms", "单次最快首字响应 ≤ 300ms"),
                new Badge("deep_thinker", "深度思考者", "brain", active && slow != null && slow.latencyMs() >= 60000,
                        slow == null ? "暂无成功耗时" : "最长耗时 " + slow.latencyMs() + "ms", "触发过 ≥ 60 秒深度推理"),
                new Badge("weekend_maker", "周末创客", "compass",
                        active && rhythm.weekendRequests() >= 10 && rhythm.weekendRatio() >= 25,
                        "周末 " + rhythm.weekendRequests() + " 次，占 " + rhythm.weekendRatio() + "%", "周末请求占比 ≥ 25%"),
                new Badge("sponsor_star", "公益领航星", "crown", active && sponsor,
                        sponsor ? "已支持 AiNexus 公益项目" : "尚未赞助", "成为 AiNexus 公益赞助支持者"));
    }
}
