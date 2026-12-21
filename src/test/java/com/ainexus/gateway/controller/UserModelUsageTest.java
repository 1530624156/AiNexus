package com.ainexus.gateway.controller;

import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.common.UsageTimeRange;
import com.ainexus.gateway.mapper.RequestAuditLogMapper;
import com.ainexus.gateway.mapper.TokenMapper;
import com.ainexus.gateway.service.DailyTokenActivityService;
import com.ainexus.gateway.service.UserQuotaService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class UserModelUsageTest {
    private final LocalDate day = LocalDate.of(2026, 12, 21);

    @Test
    void groupsOnlyTheSignedInAccountsCompletedModelRequestsWithinTheSelectedDates() throws Exception {
        JdbcDataSource db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:usage;MODE=MySQL;NON_KEYWORDS=DAY");
        var configuration = new MybatisConfiguration(new Environment("test", new JdbcTransactionFactory(), db));
        configuration.addMapper(RequestAuditLogMapper.class);
        configuration.addMapper(TokenMapper.class);
        try (var session = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession();
             var statement = session.getConnection().createStatement()) {
            statement.execute("CREATE TABLE gateway_token (account_id BIGINT, app_name VARCHAR(128), deleted INT)");
            statement.execute("INSERT INTO gateway_token VALUES (1, 'a', 0), (1, 'b', 1), (2, 'other', 0)");
            statement.execute("""
                    CREATE TABLE request_audit_log (
                        account_id BIGINT, app_name VARCHAR(128), request_model VARCHAR(128),
                        status_code INT, total_tokens BIGINT, create_time DATETIME
                    )
                    """);
            statement.execute("""
                    INSERT INTO request_audit_log VALUES
                    (1, 'a', 'model-a', 200, 10,   '2026-12-21 00:00:00'),
                    (1, 'a', 'model-a', 200, 15,   '2026-12-21 23:59:59'),
                    (1, 'a', 'model-b', 500, 0,    '2026-12-21 12:00:00'),
                    (1, 'b', 'model-a', 200, 7,    '2026-12-21 12:00:00'),
                    (2, 'a', 'model-a', 200, 1000, '2026-12-21 12:00:00'),
                    (1, 'a', 'model-a', 0,   1000, '2026-12-21 12:00:00'),
                    (1, 'a', 'model-a', 200, 1000, '2026-12-20 23:59:59'),
                    (1, 'a', 'model-a', 200, 1000, '2026-12-22 00:00:00'),
                    (1, 'a', NULL,      200, 1000, '2026-12-21 12:00:00'),
                    (1, 'a', '  ',      200, 1000, '2026-12-21 12:00:00')
                    """);
            statement.execute("ALTER TABLE request_audit_log ADD (input_tokens BIGINT DEFAULT 3, "
                    + "output_tokens BIGINT DEFAULT 2, cache_tokens BIGINT DEFAULT 1)");
            var mapper = session.getMapper(RequestAuditLogMapper.class);
            var controller = new UserPortalController(null, null, session.getMapper(TokenMapper.class), mapper,
                    null, null, mock(UserQuotaService.class), null, new DailyTokenActivityService(mapper));
            var request = new MockHttpServletRequest();
            request.setAttribute(ConsoleAuthInterceptor.ATTRIBUTE, new ConsoleSessionService.SessionAccount(1L, "one", "USER"));
            request.setParameter("accountId", "2");
            assertThat(controller.modelUsage(request, "custom", day, day)).containsExactlyInAnyOrder(
                    new RequestAuditLogMapper.ModelUsage("a", "model-a", 2, 25),
                    new RequestAuditLogMapper.ModelUsage("a", "model-b", 1, 0),
                    new RequestAuditLogMapper.ModelUsage("b", "model-a", 1, 7));
            assertThat(controller.modelUsage(request, "all", null, null))
                    .contains(new RequestAuditLogMapper.ModelUsage("a", "model-a", 4, 2025));
            assertThat(mapper.accountUsage(1L, null, null, null, null))
                    .isEqualTo(new RequestAuditLogMapper.AccountUsage(8, 1, 24, 16, 4032, 8));
            assertThat(mapper.accountUsage(1L, "a", "model-a", day.atStartOfDay(), day.plusDays(1).atStartOfDay()))
                    .isEqualTo(new RequestAuditLogMapper.AccountUsage(2, 0, 6, 4, 25, 2));
            assertThat(mapper.accountModels(1L)).containsExactly("model-a", "model-b");
            var summary = controller.usage(request, "a", "model-a", "custom", day, day);
            assertThat(summary.requests()).isEqualTo(2);
            assertThat(summary.totalTokens()).isEqualTo(25);
            assertThat(summary.cacheHitRate()).isEqualTo(25.0);
            assertThat(summary.apiKeys()).containsExactly("a");
            var calendar = controller.tokenActivity(request, "a", "model-a", "custom", day, day);
            assertThat(calendar.days()).containsExactly(new DailyTokenActivityService.Day("2026-12-21", 25, 2));
            var year = controller.tokenActivity(request, "a", null, "all", null, day);
            assertThat(year.startDate()).isEqualTo(day.minusDays(363).toString());
            assertThat(year.activeDays()).isEqualTo(2);
        }
    }

    @Test
    void usesCalendarBoundariesForPresetsAndValidatesCustomDates() {
        LocalDateTime now = day.plusDays(2).atTime(12, 30);
        assertThat(UsageTimeRange.resolve("week", null, null, now).start()).isEqualTo(day.atStartOfDay());
        assertThat(UsageTimeRange.resolve("today", null, null, now).start()).isEqualTo(now.toLocalDate().atStartOfDay());
        assertThat(UsageTimeRange.resolve("24h", null, null, now).start()).isEqualTo(now.minusHours(24));
        assertThatThrownBy(() -> UsageTimeRange.resolve("custom", day, null, now)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> UsageTimeRange.resolve("custom", day, day.minusDays(1), now)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> UsageTimeRange.resolve("custom", day, day.plusYears(2).plusDays(1), now)).isInstanceOf(BizException.class);
    }
}
