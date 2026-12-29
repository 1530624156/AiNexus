package com.ainexus.gateway.annual;

import com.ainexus.gateway.mapper.AnnualReportMapper.Rank;
import java.util.List;

// Keep only anonymous values. Ties never count as surpassed users.
record Ranks(boolean byTokens, long[] values) {
    static Ranks from(List<Rank> rows) {
        boolean tokens = rows.stream().anyMatch(r -> r.totalTokens() != null && r.totalTokens() > 0);
        return new Ranks(tokens, rows.stream().mapToLong(r -> tokens
                ? (r.totalTokens() == null ? 0 : r.totalTokens()) : r.requests()).toArray());
    }

    double percentile(long tokens, long requests) {
        if (values.length == 0 || requests == 0) return 0;
        long lower = 0;
        for (long value : values) if (value < (byTokens ? tokens : requests)) lower++;
        return Math.round(lower * 1000.0 / values.length) / 10.0;
    }
}
