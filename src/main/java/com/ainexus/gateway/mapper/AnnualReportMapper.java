package com.ainexus.gateway.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public interface AnnualReportMapper {
    String RANGE = RequestAuditLogMapper.COMPLETED_ONLY + " AND create_time >= #{start} AND create_time < #{end}";
    String PERSONAL = " FROM request_audit_log WHERE account_id = #{accountId} AND " + RANGE;

    record Slice(LocalDate date, String model, String provider, long requests, long tokens, long input,
                 long output, long cache, LocalDateTime first, LocalDateTime last) {}
    record HourRow(int hour, long requests, long tokens, int activeDays) {}
    record Stats(long successes, long streams, Long firstMs, Long latencyMs) {}
    record Rank(long accountId, Long totalTokens, long requests) {}

    @Select("""
            SELECT CAST(create_time AS DATE) AS active_date, COALESCE(NULLIF(TRIM(request_model), ''), 'unknown') AS model_name,
                   provider, COUNT(*), COALESCE(SUM(total_tokens),0), COALESCE(SUM(input_tokens),0),
                   COALESCE(SUM(output_tokens),0), COALESCE(SUM(cache_tokens),0), MIN(create_time), MAX(create_time)
            """ + PERSONAL + " GROUP BY active_date, model_name, provider")
    List<Slice> slices(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT HOUR(create_time), COUNT(*), COALESCE(SUM(total_tokens),0), COUNT(DISTINCT CAST(create_time AS DATE))"
            + PERSONAL + " GROUP BY HOUR(create_time)")
    List<HourRow> hours(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
            SELECT COUNT(CASE WHEN status_code BETWEEN 200 AND 399 THEN 1 END), COUNT(CASE WHEN stream = 1 THEN 1 END),
                   ROUND(AVG(CASE WHEN status_code BETWEEN 200 AND 399 THEN first_token_ms END)),
                   ROUND(AVG(CASE WHEN status_code BETWEEN 200 AND 399 THEN latency_ms END))
            """ + PERSONAL)
    Stats stats(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT account_id, SUM(total_tokens) AS total_tokens, COUNT(*) AS requests FROM request_audit_log "
            + "WHERE account_id IS NOT NULL AND " + RANGE + " GROUP BY account_id")
    List<Rank> ranks(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT EXISTS(SELECT 1 FROM sponsorship_order WHERE account_id = #{accountId} AND status = 'PAID')")
    boolean sponsored(@Param("accountId") long id);
}
