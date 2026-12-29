package com.ainexus.gateway.annual;

import java.util.Locale;
import java.util.regex.Pattern;
import static com.ainexus.gateway.annual.AnnualReport.*;

enum Theme {
    openai("OpenAI", "OpenAI / GPT", "翠环星城", "EMERALD ORBIT", "gpt-|(?:^|[^a-z0-9])o[134](?![0-9])|chatgpt|dall-e|whisper|text-embedding", "openai"),
    claude("Anthropic", "Anthropic / Claude", "琥珀穹城", "AMBER ATELIER", "claude", "anthropic"),
    gemini("Google", "Google / Gemini", "星澜穹宇", "AURORA PRISM", "gemini|gemma", "google|gemini"),
    deepseek("DeepSeek", "DeepSeek", "深海晶城", "ABYSSAL CRYSTAL", "deepseek", "deepseek"),
    qwen("Qwen", "Qwen / 通义", "紫宸星城", "VIOLET NEXUS", "qwen|qwq", "qwen|dashscope|aliyun"),
    other("Other", "多元模型", "曜金圣殿", "SOLAR ZENITH", "glm|kimi|minimax|doubao|grok|llama|mistral", ".*");

    final String family, label, city, english;
    private final Pattern modelPattern, providerPattern;

    Theme(String family, String label, String city, String english, String models, String providers) {
        this.family = family;
        this.label = label;
        this.city = city;
        this.english = english;
        modelPattern = Pattern.compile(models, Pattern.CASE_INSENSITIVE);
        providerPattern = Pattern.compile(providers, Pattern.CASE_INSENSITIVE);
    }

    static Theme classify(String model, String provider) {
        for (Theme theme : values()) if (theme.modelPattern.matcher(model).find()) return theme;
        if (provider != null) {
            for (Theme theme : values()) if (theme.providerPattern.matcher(provider.trim()).matches()) return theme;
        }
        return other;
    }

    City describe(Summary s, double night) {
        if (s.totalRequests() == 0) return qwen.persona("初光启程者", "你的 2026 星轨已就位，等待点亮第一盏灯。", "暂无请求，初始城市为「紫宸星城」。");
        String reason = "你请求次数最多的模型家族是 " + family + "，点亮了「" + city + "」。";
        if (s.distinctModelCount() >= 10) return persona("群星探索家", "这一程，你试过 " + s.distinctModelCount() + " 种模型。", reason);
        if (s.cacheHitRate() >= 45 && s.cacheTokens() >= 1_000_000)
            return persona("记忆炼金师", String.format(Locale.ROOT, "Prompt Cache 为你节省了 %.2f%% 的上下文算力。", s.cacheHitRate()), reason);
        if (night >= 28) return persona("午夜守灯人", String.format(Locale.ROOT, "有 %.2f%% 的灵感，诞生在深夜星光里。", night), reason);
        if (s.longestStreakDays() >= 14) return persona("不熄行者", "最长连续 " + s.longestStreakDays() + " 天，你的城邦灯火未曾熄灭。", reason);
        if (s.totalTokens() >= 100_000_000L) return persona("算力领航员", "跨越亿级 Token 天际线，铸就全年高光。", reason);
        return persona("灵感建筑师", "用 " + s.activeDays() + " 天的对话，亲手搭起你的 2026 年度之城。", reason);
    }

    private City persona(String title, String tagline, String reason) {
        return new City(name(), city, english, family, label, title, tagline, reason);
    }
}
