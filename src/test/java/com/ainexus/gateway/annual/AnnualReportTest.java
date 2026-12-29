package com.ainexus.gateway.annual;

import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService.SessionAccount;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.config.JacksonConfig;
import com.ainexus.gateway.controller.AnnualReportController;
import com.ainexus.gateway.entity.Account;
import com.ainexus.gateway.mapper.AccountMapper;
import com.ainexus.gateway.mapper.AnnualReportMapper;
import com.ainexus.gateway.mapper.AnnualReportMapper.*;
import com.ainexus.gateway.redis.RedisSupport;
import com.ainexus.gateway.service.ModelAuthorizationService;
import com.ainexus.gateway.service.RouteCacheService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockHttpServletRequest;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import static com.ainexus.gateway.annual.AnnualReportService.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnnualReportTest {
    private SqlSession session;
    private AnnualReportMapper mapper;
    private final AccountMapper accounts = mock(AccountMapper.class);
    private final RouteCacheService routes = mock(RouteCacheService.class);
    private final ModelAuthorizationService authorization = mock(ModelAuthorizationService.class);
    private final RedisSupport offline = new RedisSupport("unused", 0, "", 0);
    private AnnualReportService service;

    @BeforeEach void setup() throws Exception {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        var configuration = new MybatisConfiguration(new Environment("test", new JdbcTransactionFactory(), db));
        configuration.addMapper(AnnualReportMapper.class);
        session = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession();
        mapper = session.getMapper(AnnualReportMapper.class);
        try (var sql = session.getConnection().createStatement()) {
            sql.execute("CREATE TABLE sponsorship_order(account_id BIGINT, status VARCHAR(20))");
            sql.execute("INSERT INTO sponsorship_order VALUES (1,'PAID'),(2,'PENDING')");
            sql.execute("""
                CREATE TABLE request_audit_log(account_id BIGINT, create_time DATETIME, request_model VARCHAR(128),
                    provider VARCHAR(64), status_code INT, stream INT, total_tokens BIGINT, input_tokens BIGINT,
                    output_tokens BIGINT, cache_tokens BIGINT, first_token_ms BIGINT, latency_ms BIGINT)
                """);
            sql.execute("""
                INSERT INTO request_audit_log VALUES
                (1,'2026-01-01 00:00:00','gpt-a','qwen',200,1,10,5,0,5,10,NULL),
                (1,'2026-01-31 23:00:00','qwen','openai',399,1,20,10,5,5,NULL,30),
                (1,'2026-01-31 23:10:00','qwen','custom',400,0,10,5,0,5,900,999),
                (1,'2026-01-31 05:00:00','gpt-a',NULL,199,0,60,10,40,10,500,500),
                (1,'2026-02-01 04:00:00','qwen','custom',201,0,0,0,0,0,20,60),
                (1,'2026-12-31 23:59:59','qwen',NULL,500,0,0,0,0,0,100,100),
                (2,'2026-02-01 04:00:00','alias','google',500,0,0,0,0,0,900,999),
                (3,'2026-02-01 04:00:00','alias','google',200,0,5000000000,0,0,0,NULL,NULL),
                (1,'2025-12-31 23:59:59','excluded',NULL,200,1,999,0,0,0,999,999),
                (1,'2027-01-01 00:00:00','excluded',NULL,200,1,999,0,0,0,999,999),
                (1,'2026-02-02 00:00:00','pending',NULL,0,1,999,0,0,0,999,999),
                (4,'2026-02-02 00:00:00','pending',NULL,0,1,999,0,0,0,999,999),
                (NULL,'2026-02-02 00:00:00','anonymous',NULL,200,1,999,0,0,0,999,999)
                """);
        }
        when(accounts.selectById(anyLong())).thenAnswer(call -> {
            Account a = new Account();
            a.setId(call.getArgument(0));
            a.setUsername("user" + a.getId());
            a.setCreateTime(START.plusHours(1));
            return a;
        });
        when(routes.getAvailableModels()).thenReturn(List.of("qwen", "other"));
        when(authorization.authorizedModels(1L)).thenReturn(Set.of("qwen", "hidden"));
        service = new AnnualReportService(accounts, mapper, routes, authorization, new ReportCache(offline));
    }

    @AfterEach void close() { session.close(); }

    @Test void aggregatesCompletedPersonalRequestsAcrossMonths() {
        var report = service.generate(1, END.plusDays(2));
        assertThat(report.account()).isEqualTo(new AnnualReport.Profile(1,"user1",START.plusHours(1),365,1,true));
        assertThat(report.coverageEnd()).isEqualTo(END.minusSeconds(1));
        assertThat(report.heightMetric()).isEqualTo("tokens");
        assertThat(report.summary()).isEqualTo(new AnnualReport.Summary(100,30,45,25,45.45,6,3,50,2,4,5,2,
                LocalDate.of(2026,1,31),LocalDate.of(2026,2,1),33.33,15L,45L,33.3,3));
        assertThat(report.daily()).extracting(AnnualReport.Day::topModel).containsExactly("gpt-a","qwen","qwen","qwen");
        assertThat(report.daily().get(1).topFamily()).isEqualTo("Qwen");
        assertThat(report.monthly()).containsExactly(new AnnualReport.Month("2026-01",2,100,4),
                new AnnualReport.Month("2026-02",1,0,1),new AnnualReport.Month("2026-12",1,0,1));
        assertThat(report.hourly()).hasSize(24);
        assertThat(report.hourly().get(23)).isEqualTo(new AnnualReport.Hour(23,3,30));
        assertThat(report.hourly().get(22)).isEqualTo(new AnnualReport.Hour(22,0,0));
        assertThat(report.milestones().peakHour()).isEqualTo(23);
        assertThat(report.milestones().lateNightRatio()).isEqualTo(83.33);
        assertThat(report.milestones().peakDay().totalTokens()).isEqualTo(90);
        assertThat(report.milestones().firstActiveTime()).isEqualTo(START);
        assertThat(report.milestones().lastActiveTime()).isEqualTo(END.minusSeconds(1));
        assertThat(report.topModels().getFirst()).isEqualTo(new AnnualReport.Model("qwen","Qwen","qwen",4,66.67,30,30,10));
        assertThat(report.families().getFirst().family()).isEqualTo("Qwen");
        assertThat(report.city().dominantFamily()).isEqualTo("Qwen");
        assertThat(service.report(3).summary().totalTokens()).isEqualTo(5_000_000_000L);
    }

    @Test void inactiveHasEmptyCollectionsAndNullMilestones() {
        var r = service.report(4);
        assertThat(r.hasActivity()).isFalse();
        assertThat(r.heightMetric()).isEqualTo("none");
        assertThat(r.hourly()).hasSize(24).allMatch(h -> h.requests()==0 && h.totalTokens()==0);
        assertThat(r.daily()).isEmpty();
        assertThat(r.monthly()).isEmpty();
        assertThat(r.topModels()).isEmpty();
        assertThat(r.families()).isEmpty();
        assertThat(r.milestones().peakDay()).isNull();
        assertThat(r.milestones().peakHour()).isNull();
        assertThat(r.city().themeKey()).isEqualTo("qwen");
        assertThat(r.city().personaTitle()).isEqualTo("初光启程者");
    }

    @Test void zeroTokensAndNoSuccessfulLatency() {
        var r = service.report(2);
        assertThat(r.hasActivity()).isTrue();
        assertThat(r.heightMetric()).isEqualTo("requests");
        assertThat(r.account().isSponsor()).isFalse();
        assertThat(r.summary().avgFirstTokenMs()).isNull();
        assertThat(r.summary().avgLatencyMs()).isNull();
        assertThat(r.summary().cacheHitRate()).isZero();
        assertThat(r.topModels().getFirst().tokenShare()).isZero();
        assertThat(r.city().themeKey()).isEqualTo("gemini");
    }

    @Test void allZeroSiteRanksByRequestsAndExcludesTies() {
        var ranks = Ranks.from(List.of(new Rank(1,0L,2),new Rank(2,null,1),new Rank(3,0L,2)));
        assertThat(ranks.percentile(0,2)).isEqualTo(33.3);
        assertThat(Ranks.from(List.of()).percentile(0,1)).isZero();
    }

    @Test void missingIdentityRejectedAndQueryCannotSwitchAccounts() {
        var controller = new AnnualReportController(service);
        var request = new MockHttpServletRequest();
        request.setParameter("accountId","3");
        assertThatThrownBy(() -> controller.report(request)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getStatus()).isEqualTo(401));
        for (long id : new long[]{1,2,1,2}) {
            request.setAttribute(ConsoleAuthInterceptor.ATTRIBUTE,new SessionAccount(id,"ignored","USER"));
            assertThat(controller.report(request).account().id()).isEqualTo(id);
            verify(accounts,times(1)).selectById(id);
        }
    }

    @Test void unavailableOptionalDataAndOfflineCaches() {
        var mockMapper = mock(AnnualReportMapper.class, delegatesToMapper());
        doThrow(new IllegalStateException()).when(mockMapper).sponsored(anyLong());
        when(routes.getAvailableModels()).thenThrow(new IllegalStateException());
        var reports = new AnnualReportService(accounts,mockMapper,routes,authorization,new ReportCache(offline));
        var first = reports.report(1);
        assertThat(first.account().isSponsor()).isFalse();
        assertThat(first.account().authorizedModelCount()).isZero();
        assertThat(reports.report(1)).isSameAs(first);
        reports.report(2);
        verify(mockMapper).slices(1,START,END);
        verify(mockMapper).ranks(START,END);
    }

    private org.mockito.stubbing.Answer<Object> delegatesToMapper() {
        return org.mockito.AdditionalAnswers.delegatesTo(mapper);
    }

    @Test @SuppressWarnings("unchecked") void redisRoundTripAvoidsRepeatQueries() {
        RedisSupport redis = mock(RedisSupport.class);
        RedissonClient client = mock(RedissonClient.class);
        when(redis.execute(any(),any())).thenAnswer(call -> call.<Function<RedissonClient,Object>>getArgument(0).apply(client));
        Map<String,String> data = new HashMap<>();
        String prefix = "ainexus:annual-report:2026:";
        for (String suffix : List.of("user:1","user:2","global-ranks")) {
            RBucket<String> bucket = mock(RBucket.class);
            when(client.<String>getBucket(prefix + suffix, StringCodec.INSTANCE)).thenReturn(bucket);
            when(bucket.get()).thenAnswer(i -> data.get(suffix));
            doAnswer(i -> data.put(suffix,i.getArgument(0))).when(bucket).set(anyString(),
                    eq(Duration.ofMinutes(suffix.startsWith("user") ? 10 : 30)));
        }
        var audit = mock(AnnualReportMapper.class, delegatesToMapper());
        var reports = new AnnualReportService(accounts,audit,routes,authorization,new ReportCache(redis));
        var r = reports.report(1);
        assertThat(reports.report(1)).isEqualTo(r);
        assertThat(reports.report(2).account().id()).isEqualTo(2);
        assertThat(data).hasSize(3);
        verify(audit).slices(1,START,END);
        verify(audit).ranks(START,END);
    }

    @Test void jacksonContract() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(JacksonConfig.class)) {
            var builder = new Jackson2ObjectMapperBuilder().featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            context.getBean(Jackson2ObjectMapperBuilderCustomizer.class).customize(builder);
            var json = builder.build();
            var report = service.generate(1,LocalDateTime.of(2026,12,29,17,10));
            var node = json.readTree(json.writeValueAsString(report));
            assertThat(node.fieldNames()).toIterable().containsExactlyInAnyOrder("year","generatedAt","timezone","coverageStart",
                    "coverageEnd","account","hasActivity","heightMetric","city","summary","milestones","hourly","topModels","families","daily","monthly");
            assertThat(node.at("/account/isSponsor").booleanValue()).isTrue();
            assertThat(node.at("/account/sponsor").isMissingNode()).isTrue();
            assertThat(node.at("/coverageEnd").asText()).isEqualTo("2026-12-29 17:10:00");
            assertThat(node.at("/generatedAt")).isEqualTo(node.at("/coverageEnd"));
            assertThat(node.at("/daily/0/date").asText()).isEqualTo("2026-01-01");
            assertThat(node.at("/monthly/0/month").asText()).isEqualTo("2026-01");
            assertThat(node.at("/milestones/firstActiveTime").asText()).isEqualTo("2026-01-01 00:00:00");
        }
    }
}
