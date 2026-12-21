package com.ainexus.gateway.mapper;

import com.ainexus.gateway.entity.RequestAuditLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** 异步请求审计日志 Mapper。 */
@Mapper
public interface RequestAuditLogMapper extends BaseMapper<RequestAuditLog> {
    /** Pending audit rows describe in-flight or interrupted requests; they must not affect usage or quota totals. */
    // MyBatis parses @Select <script> as XML: use SQL != instead of raw <> (unescaped '<' breaks startup).
    String COMPLETED_ONLY = "status_code != 0";

    @Select("<script>SELECT COALESCE(SUM(prompt_tokens), 0) FROM request_audit_log "
            + "WHERE " + COMPLETED_ONLY + " AND create_time &gt;= #{periodStart} AND app_name IN "
            + "<foreach collection='appNames' item='name' open='(' separator=',' close=')'>#{name}</foreach></script>")
    Long sumPromptTokensByAppNamesSince(@Param("appNames") List<String> appNames,
                                        @Param("periodStart") LocalDateTime periodStart);

    @Select("SELECT COUNT(*) AS requests, COALESCE(SUM(total_tokens), 0) AS totalTokens, "
            + "COUNT(DISTINCT account_id) AS activeUsers FROM request_audit_log WHERE " + COMPLETED_ONLY + " AND create_time >= #{start}")
    AuditOverviewSummary overviewSince(@Param("start") LocalDateTime start);

    String ACCOUNT_USAGE_WHERE = " WHERE account_id = #{accountId} AND " + COMPLETED_ONLY
            + "<if test='start != null'> AND create_time &gt;= #{start} AND create_time &lt; #{end}</if> ";

    @Select("<script>SELECT app_name AS appName, request_model AS model, COUNT(*) AS requests, "
            + "COALESCE(SUM(total_tokens), 0) AS totalTokens FROM request_audit_log "
            + ACCOUNT_USAGE_WHERE + "AND TRIM(request_model) != '' GROUP BY app_name, request_model</script>")
    List<ModelUsage> modelUsageByKey(@Param("accountId") Long accountId, @Param("start") LocalDateTime start,
                                    @Param("end") LocalDateTime end);

    @Select("<script>SELECT COUNT(*) AS requests, COUNT(CASE WHEN status_code &gt;= 400 THEN 1 END) AS errors, "
            + "COALESCE(SUM(input_tokens), 0) AS inputTokens, COALESCE(SUM(output_tokens), 0) AS outputTokens, "
            + "COALESCE(SUM(total_tokens), 0) AS totalTokens, COALESCE(SUM(cache_tokens), 0) AS cacheTokens "
            + "FROM request_audit_log" + ACCOUNT_USAGE_WHERE
            + "<if test='appName != null and appName != \"\"'> AND app_name = #{appName}</if>"
            + "<if test='model != null and model != \"\"'> AND request_model = #{model}</if></script>")
    AccountUsage accountUsage(@Param("accountId") Long accountId, @Param("appName") String appName,
                              @Param("model") String model, @Param("start") LocalDateTime start,
                              @Param("end") LocalDateTime end);

    @Select("SELECT DISTINCT request_model FROM request_audit_log WHERE account_id = #{accountId} "
            + "AND " + COMPLETED_ONLY + " AND TRIM(request_model) != '' ORDER BY request_model")
    List<String> accountModels(@Param("accountId") Long accountId);

    @Select("<script>SELECT COUNT(*) AS requests, COALESCE(SUM(input_tokens), 0) AS inputTokens, "
            + "COALESCE(SUM(output_tokens), 0) AS outputTokens, COALESCE(SUM(total_tokens), 0) AS totalTokens, "
            + "COALESCE(SUM(cache_tokens), 0) AS cacheTokens FROM request_audit_log <where>"
            + " AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}"
            + "<if test='user != null and user != \"\"'> AND user_name = #{user}</if>"
            + "<if test='provider != null and provider != \"\"'> AND provider = #{provider}</if>"
            + "<if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if>"
            + "</where></script>")
    AuditUsageTotals usageTotals(@Param("user") String user, @Param("provider") String provider, @Param("apiType") String apiType,
                                 @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("<script>"
            + "SELECT 'providers' AS dimension, provider AS name, COUNT(*) AS requests, COALESCE(SUM(input_tokens), 0) AS inputTokens, COALESCE(SUM(total_tokens), 0) AS totalTokens, COALESCE(SUM(cache_tokens), 0) AS cacheTokens FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND provider IS NOT NULL AND provider != ''</where> GROUP BY provider "
            + "UNION ALL SELECT 'channels', target_channel, COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cache_tokens), 0) FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND target_channel IS NOT NULL AND target_channel != ''</where> GROUP BY target_channel "
            + "UNION ALL SELECT 'upstreamAccounts', upstream_account, COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cache_tokens), 0) FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND upstream_account IS NOT NULL AND upstream_account != ''</where> GROUP BY upstream_account "
            + "UNION ALL SELECT 'modelGroups', model_group_names, COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cache_tokens), 0) FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND model_group_names IS NOT NULL AND model_group_names != ''</where> GROUP BY model_group_names "
            + "UNION ALL SELECT 'models', request_model, COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cache_tokens), 0) FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND request_model IS NOT NULL AND request_model != ''</where> GROUP BY request_model "
            + "UNION ALL SELECT 'userGroups', user_group_names, COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cache_tokens), 0) FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND user_group_names IS NOT NULL AND user_group_names != ''</where> GROUP BY user_group_names "
            + "UNION ALL SELECT 'users', user_name, COUNT(*), COALESCE(SUM(input_tokens), 0), COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cache_tokens), 0) FROM request_audit_log <where> AND " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end}<if test='user != null and user != \"\"'> AND user_name = #{user}</if><if test='provider != null and provider != \"\"'> AND provider = #{provider}</if><if test='apiType != null and apiType != \"\"'> AND api_type = #{apiType}</if> AND user_name IS NOT NULL AND user_name != ''</where> GROUP BY user_name"
            + "</script>")
    List<AuditUsageDistribution> usageDistributions(@Param("user") String user, @Param("provider") String provider, @Param("apiType") String apiType,
                                                     @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT 'users' AS dimension, user_name AS name FROM request_audit_log WHERE " + COMPLETED_ONLY + " AND user_name IS NOT NULL AND user_name != '' GROUP BY user_name "
            + "UNION ALL SELECT 'providers', provider FROM request_audit_log WHERE " + COMPLETED_ONLY + " AND provider IS NOT NULL AND provider != '' GROUP BY provider "
            + "UNION ALL SELECT 'apiTypes', api_type FROM request_audit_log WHERE " + COMPLETED_ONLY + " AND api_type IS NOT NULL AND api_type != '' GROUP BY api_type")
    List<AuditFilterOption> usageFilterOptions();

    @Select("<script>SELECT DATE(create_time) AS day, COALESCE(SUM(total_tokens), 0) AS totalTokens, COUNT(*) AS requests "
            + "FROM request_audit_log WHERE " + COMPLETED_ONLY + " AND create_time &gt;= #{start} AND create_time &lt; #{end} "
            + "<if test='accountId != null'>AND account_id = #{accountId} </if>"
            + "<if test='username != null and username != \"\"'>AND user_name = #{username} </if>"
            + "<if test='appName != null and appName != \"\"'>AND app_name = #{appName} </if>"
            + "<if test='requestModel != null and requestModel != \"\"'>AND request_model = #{requestModel} </if>"
            + "<if test='provider != null and provider != \"\"'>AND provider = #{provider} </if>"
            + "<if test='apiType != null and apiType != \"\"'>AND api_type = #{apiType} </if>"
            + "GROUP BY DATE(create_time) ORDER BY day</script>")
    List<DailyTokenActivity> dailyTokenActivity(@Param("accountId") Long accountId, @Param("username") String username,
                                                  @Param("appName") String appName, @Param("requestModel") String requestModel,
                                                  @Param("provider") String provider, @Param("apiType") String apiType,
                                                  @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    record AuditOverviewSummary(long requests, long totalTokens, long activeUsers) { }
    record ModelUsage(String appName, String model, long requests, long totalTokens) { }
    record AccountUsage(long requests, long errors, long inputTokens, long outputTokens, long totalTokens, long cacheTokens) { }
    record AuditUsageTotals(long requests, long inputTokens, long outputTokens, long totalTokens, long cacheTokens) { }
    record AuditUsageDistribution(String dimension, String name, long requests, long inputTokens, long totalTokens, long cacheTokens) { }
    record AuditFilterOption(String dimension, String name) { }
    record DailyTokenActivity(java.time.LocalDate day, long totalTokens, long requests) { }
}
