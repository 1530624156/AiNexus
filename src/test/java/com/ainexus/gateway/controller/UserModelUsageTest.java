package com.ainexus.gateway.controller;

import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.common.UsageTimeRange;
import com.ainexus.gateway.mapper.RequestAuditLogMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UserModelUsageTest {
    private final LocalDate day = LocalDate.of(2026, 12, 21);

    @Test
    void groupsOnlyTheSignedInAccountsCompletedModelRequestsWithinTheSelectedDates() throws Exception {
        JdbcDataSource db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:usage;MODE=MySQL");
        Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), db));
        configuration.addMapper(RequestAuditLogMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(configuration).openSession();
             var statement = session.getConnection().createStatement()) {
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
            var controller = new UserPortalController(null, null, null, session.getMapper(RequestAuditLogMapper.class),
                    null, null, null, null, null);
            var request = new MockHttpServletRequest();
            request.setAttribute(ConsoleAuthInterceptor.ATTRIBUTE, new ConsoleSessionService.SessionAccount(1L, "one", "USER"));
            request.setParameter("accountId", "2");
            assertThat(controller.modelUsage(request, "custom", day, day)).containsExactlyInAnyOrder(
                    new RequestAuditLogMapper.ModelUsage("a", "model-a", 2, 25),
                    new RequestAuditLogMapper.ModelUsage("a", "model-b", 1, 0),
                    new RequestAuditLogMapper.ModelUsage("b", "model-a", 1, 7));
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
