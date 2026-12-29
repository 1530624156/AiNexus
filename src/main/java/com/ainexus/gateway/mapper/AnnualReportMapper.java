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
                 long output, long cache, LocalDateTime first, LocalDateTime last, long errors) {}
    record HourRow(int hour, long requests, long tokens, int activeDays) {}
    record Stats(long successes, long streams, Long firstMs, Long latencyMs, long totalMs, Long fastest, long samples) {}
    record Call(LocalDateTime time, String model, long tokens, Long latency) {}
    record KeyUsage(String name, long requests, long tokens) {}
    record TypeUsage(String type, long requests) {}
    record Rank(long accountId, Long totalTokens, long requests) {}

    @Select("""
            SELECT CAST(create_time AS DATE) AS active_date, COALESCE(NULLIF(TRIM(request_model), ''), 'unknown') AS model_name,
                   provider, COUNT(*), COALESCE(SUM(total_tokens),0), COALESCE(SUM(input_tokens),0),
                   COALESCE(SUM(output_tokens),0), COALESCE(SUM(cache_tokens),0), MIN(create_time), MAX(create_time),
                   COUNT(CASE WHEN status_code < 200 OR status_code >= 400 THEN 1 END) AS error_count
            """ + PERSONAL + " GROUP BY active_date, model_name, provider")
    List<Slice> slices(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT HOUR(create_time), COUNT(*), COALESCE(SUM(total_tokens),0), COUNT(DISTINCT CAST(create_time AS DATE))"
            + PERSONAL + " GROUP BY HOUR(create_time)")
    List<HourRow> hours(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
            SELECT COUNT(CASE WHEN status_code BETWEEN 200 AND 399 THEN 1 END), COUNT(CASE WHEN stream = 1 THEN 1 END),
                   ROUND(AVG(CASE WHEN status_code BETWEEN 200 AND 399 THEN first_token_ms END)),
                   ROUND(AVG(CASE WHEN status_code BETWEEN 200 AND 399 THEN latency_ms END)),
                   COALESCE(SUM(CASE WHEN latency_ms > 0 THEN latency_ms ELSE 0 END),0),
                   MIN(CASE WHEN status_code BETWEEN 200 AND 399 AND first_token_ms > 0 THEN first_token_ms END),
                   COUNT(CASE WHEN status_code BETWEEN 200 AND 399 AND latency_ms > 0 THEN 1 END)
            """ + PERSONAL)
    Stats stats(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    String CALL = "SELECT create_time, COALESCE(NULLIF(TRIM(request_model), ''), 'unknown') AS call_model, "
            + "COALESCE(total_tokens,0), latency_ms" + PERSONAL;
    String POSITIVE_SUCCESS = " AND status_code BETWEEN 200 AND 399 AND latency_ms > 0";

    @Select(CALL + " AND HOUR(create_time) BETWEEN 0 AND 4"
            + " ORDER BY CAST(create_time AS TIME(6)) DESC, create_time DESC, id DESC LIMIT 1")
    Call night(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select(CALL + " AND HOUR(create_time) BETWEEN 5 AND 8"
            + " ORDER BY CAST(create_time AS TIME(6)), create_time, id LIMIT 1")
    Call morning(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select(CALL + " AND total_tokens > 0 ORDER BY total_tokens DESC, create_time, id LIMIT 1")
    Call largest(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select(CALL + POSITIVE_SUCCESS + " ORDER BY latency_ms DESC, create_time, id LIMIT 1")
    Call longest(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT latency_ms" + PERSONAL + POSITIVE_SUCCESS + " ORDER BY latency_ms LIMIT 1 OFFSET #{position}")
    Long latency(@Param("accountId") long id, @Param("start") LocalDateTime start,
                 @Param("end") LocalDateTime end, @Param("position") long position);

    @Select("SELECT COALESCE(NULLIF(TRIM(api_key_name), ''), NULLIF(TRIM(app_name), ''), '默认密钥') AS key_label, "
            + "COUNT(*) AS calls_count, COALESCE(SUM(total_tokens),0) AS token_count" + PERSONAL
            + " GROUP BY key_label ORDER BY calls_count DESC, token_count DESC, key_label LIMIT 5")
    List<KeyUsage> keys(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT COALESCE(NULLIF(TRIM(api_type), ''), 'chat_completions') AS api_kind, COUNT(*) AS calls_count"
            + PERSONAL + " GROUP BY api_kind ORDER BY calls_count DESC, api_kind")
    List<TypeUsage> types(@Param("accountId") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT account_id, SUM(total_tokens) AS total_tokens, COUNT(*) AS requests FROM request_audit_log "
            + "WHERE account_id IS NOT NULL AND " + RANGE + " GROUP BY account_id")
    List<Rank> ranks(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT EXISTS(SELECT 1 FROM sponsorship_order WHERE account_id = #{accountId} AND status = 'PAID')")
    boolean sponsored(@Param("accountId") long id);
}
