package com.ainexus.gateway.annual;

import com.ainexus.gateway.mapper.AnnualReportMapper.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.List;
import static com.ainexus.gateway.annual.AnnualReportService.START;
import static org.assertj.core.api.Assertions.assertThat;

class ThemeTest {
    @ParameterizedTest
    @CsvSource({
            "GPT-5,google,openai,OpenAI,翠环星城,EMERALD ORBIT",
            "vendor/Claude,openai,claude,Anthropic,琥珀穹城,AMBER ATELIER",
            "Gemma,anthropic,gemini,Google,星澜穹宇,AURORA PRISM",
            "DeepSeek-r1,google,deepseek,DeepSeek,深海晶城,ABYSSAL CRYSTAL",
            "QwQ,openai,qwen,Qwen,紫宸星城,VIOLET NEXUS",
            "kimi,openai,other,Other,曜金圣殿,SOLAR ZENITH"
    })
    void modelOverridesProvider(String model, String provider, String key, String family, String name, String english) {
        Theme theme = Theme.classify(model,provider);
        assertThat(theme.name()).isEqualTo(key);
        assertThat(theme.family).isEqualTo(family);
        assertThat(theme.city).isEqualTo(name);
        assertThat(theme.english).isEqualTo(english);
    }

    @ParameterizedTest
    @CsvSource({"openai,openai","anthropic,claude","google,gemini","gemini,gemini","deepseek,deepseek",
            "qwen,qwen","DashScope,qwen","aliyun,qwen","custom,other"})
    void providerFallback(String provider, Theme expected) {
        assertThat(Theme.classify("alias",provider)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "0,10,1000000,28,14,100000000,初光启程者,你的 2026 星轨已就位，等待点亮第一盏灯。",
            "20,10,1000000,28,14,100000000,群星探索家,这一程，你试过 10 种模型。",
            "20,9,1000000,28,14,100000000,记忆炼金师,Prompt Cache 为你节省了 45.00% 的上下文算力。",
            "20,9,999999,28,14,100000000,午夜守灯人,有 28.00% 的灵感，诞生在深夜星光里。",
            "20,9,999999,27.99,14,100000000,不熄行者,最长连续 14 天，你的城邦灯火未曾熄灭。",
            "20,9,999999,27.99,13,100000000,算力领航员,跨越亿级 Token 天际线，铸就全年高光。",
            "20,9,999999,27.99,13,99999999,灵感建筑师,用 15 天的对话，亲手搭起你的 2026 年度之城。"
    })
    void firstMatchingPersona(long requests, int models, long cache, double night, int streak, long tokens,
                              String title, String tagline) {
        var summary = new AnnualReport.Summary(tokens,0,0,cache,45,requests,0,0,models,15,0,streak,null,null,0,null,null,0,0);
        var city = Theme.claude.describe(summary, night);
        assertThat(city.personaTitle()).isEqualTo(title);
        assertThat(city.personaTagline()).isEqualTo(tagline);
        assertThat(city.themeKey()).isEqualTo(requests == 0 ? "qwen" : "claude");
    }

    @Test void tiedLeadersAndStreaksAreStableWithUnorderedRows() {
        var rows = List.of(row(3,"qwen"),row(3,"claude"),row(0,"qwen"),row(0,"claude"));
        var profile = new AnnualReport.Profile(1,"user",START,1,0,false);
        var r = new ReportActivity(rows).build(START,START,profile,List.of(new HourRow(5,2,0,1),new HourRow(0,2,0,1)),
                new Stats(0,0,null,null,0,null,0),Ranks.from(List.of()),ReportDetails.EMPTY);
        assertThat(r.summary().longestStreakStart()).isEqualTo(START.toLocalDate());
        assertThat(r.milestones().firstActiveModel()).isEqualTo("claude");
        assertThat(r.milestones().peakDay().date()).isEqualTo(START.toLocalDate());
        assertThat(r.milestones().peakHour()).isZero();
        assertThat(r.daily()).allMatch(d -> d.topModel().equals("claude"));
        assertThat(r.city().themeKey()).isEqualTo("claude");
    }

    private Slice row(int day, String model) {
        var t = START.plusDays(day);
        return new Slice(t.toLocalDate(),model,null,1,0,0,0,0,t,t,0);
    }
}
