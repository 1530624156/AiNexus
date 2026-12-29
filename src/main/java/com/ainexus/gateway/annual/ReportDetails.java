package com.ainexus.gateway.annual;

import com.ainexus.gateway.mapper.AnnualReportMapper;
import com.ainexus.gateway.mapper.AnnualReportMapper.*;
import java.time.format.DateTimeFormatter;
import java.util.List;
import static com.ainexus.gateway.annual.AnnualReport.*;
import static com.ainexus.gateway.annual.AnnualReportService.*;

record ReportDetails(Moments moments, Long p50, Long p95, List<KeyUsage> keys, List<TypeUsage> types) {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    static final ReportDetails EMPTY = new ReportDetails(new Moments(null,null,null,null), null,null,List.of(),List.of());

    static ReportDetails load(AnnualReportMapper mapper, long id, long samples) {
        Moment night = moment(mapper.night(id, START, END));
        Moment morning = moment(mapper.morning(id, START, END));
        Moment largest = moment(mapper.largest(id, START, END));
        Call slow = samples == 0 ? null : mapper.longest(id, START, END);
        LatencyMoment longest = slow == null ? null : new LatencyMoment(slow.time().toLocalDate(),
                CLOCK.format(slow.time()), slow.time(), slow.model(), slow.tokens(), slow.latency());
        Long median = samples == 0 ? null : mapper.latency(id, START, END, samples / 2);
        Long p95 = samples == 0 ? null : mapper.latency(id, START, END, samples / 20 * 19 + samples % 20 * 19 / 20);
        return new ReportDetails(new Moments(night, morning, largest, longest), median, p95,
                mapper.keys(id, START, END), mapper.types(id, START, END));
    }

    private static Moment moment(Call call) {
        return call == null ? null : new Moment(call.time().toLocalDate(), CLOCK.format(call.time()),
                call.time(), call.model(), call.tokens());
    }

    Speed speed(Stats stats, long requests, int best) {
        long ms = stats.totalMs();
        return new Speed(ms, Math.round(ms / 60000.0), Math.round(ms / 360000.0) / 10.0,
                stats.fastest(), p50, p95, requests - stats.successes(), best);
    }

    static double share(long count, long requests) {
        return requests == 0 ? 0 : Math.round(count * 1000.0 / requests) / 10.0;
    }

    Arsenal arsenal(long requests) {
        return new Arsenal(keys.stream().map(k -> new ApiKey(k.name(), k.requests(),
                share(k.requests(), requests), k.tokens())).toList(),
                types.stream().map(t -> new ApiType(t.type(), switch (t.type()) {
                    case "chat_completions" -> "Chat Completions";
                    case "responses" -> "Responses API";
                    case "openai_compatible" -> "OpenAI 兼容";
                    default -> t.type();
                }, t.requests(), share(t.requests(), requests))).toList());
    }
}
