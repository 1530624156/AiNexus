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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockHttpServletRequest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import static com.ainexus.gateway.annual.AnnualReportService.*;
import static com.ainexus.gateway.annual.AnnualReport.*;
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
            sql.execute("ALTER TABLE request_audit_log ADD id BIGINT AUTO_INCREMENT PRIMARY KEY");
            sql.execute("ALTER TABLE request_audit_log ADD api_key_name VARCHAR(128)");
            sql.execute("ALTER TABLE request_audit_log ADD app_name VARCHAR(128)");
            sql.execute("ALTER TABLE request_audit_log ADD api_type VARCHAR(64)");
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

    @Test void fullCalendarAndDerivedMetrics() {
        var r = service.report(1);
        assertThat(r.monthlyFull()).hasSize(12);
        assertThat(r.monthlyFull().getFirst()).isEqualTo(r.monthly().getFirst());
        assertThat(r.monthlyFull().get(2)).isEqualTo(new Month("2026-03",0,0,0));
        assertThat(r.monthlyFull().getLast()).isEqualTo(new Month("2026-12",1,0,1));
        assertThat(r.weekdays()).extracting(Weekday::label).containsExactly("周一","周二","周三","周四","周五","周六","周日");
        assertThat(r.weekdays().get(5)).isEqualTo(new Weekday(6,"周六",3,90));
        assertThat(r.rhythm().weekdayRequests()).isEqualTo(2);
        assertThat(r.rhythm().weekendRequests()).isEqualTo(4);
        assertThat(r.rhythm().weekendRatio()).isEqualTo(66.7);
        assertThat(r.rhythm().rhythmTag()).isEqualTo("周末极客");
        assertThat(r.speed()).isEqualTo(new Speed(1689,0,0,10L,60L,60L,3,1));
        assertThat(r.conversions().estimatedChars()).isEqualTo(27);
        assertThat(r.conversions().threeBodyBooks()).isZero();
        assertThat(r.conversions().codeLines()).isEqualTo(4);
        assertThat(r.conversions().outputInputRatio()).isEqualTo(1.5);
        assertThat(r.conversions().avgTokensPerRequest()).isEqualTo(17);
        assertThat(r.conversions().dialogStyle()).isEqualTo("高产创作引擎");
        assertThat(r.evolution()).isEqualTo(new Evolution("初段","qwen","近期","qwen",false,"2026-01",100,4));
        assertThat(r.radar()).extracting(Radar::key).containsExactly("scale","diversity","cache","resilience","night","speed");
        assertThat(r.radar()).extracting(Radar::score).containsExactly(6,17,64,4,100,60);
    }

    @Test void emptyEvenForSponsor() throws Exception {
        try (var sql = session.getConnection().createStatement()) {
            sql.execute("INSERT INTO sponsorship_order VALUES(4,'PAID')");
        }
        var r = service.report(4);
        assertThat(r.account().isSponsor()).isTrue();
        assertThat(r.moments()).isEqualTo(new Moments(null,null,null,null));
        assertThat(r.monthlyFull()).hasSize(12).allMatch(m -> m.requests()==0 && m.totalTokens()==0 && m.activeDays()==0);
        assertThat(r.weekdays()).hasSize(7).allMatch(d -> d.requests()==0 && d.totalTokens()==0);
        assertThat(r.radar()).hasSize(6).allMatch(a -> a.score()==0);
        assertThat(r.badges()).hasSize(10).noneMatch(Badge::unlocked);
        assertThat(r.rhythm().rhythmTag()).isEqualTo("蓄势待发");
        assertThat(r.speed()).isEqualTo(new Speed(0,0,0,null,null,null,0,0));
        assertThat(r.conversions().dialogStyle()).isEqualTo("初光探索者");
        assertThat(r.arsenal()).isEqualTo(new Arsenal(List.of(),List.of()));
        assertThat(r.evolution()).isEqualTo(new Evolution("初段",null,"近期",null,false,null,0,0));
    }

    @Test void singleDayZeroTokenUsesRequests() {
        var r = service.report(2);
        assertThat(r.speed()).isEqualTo(new Speed(999,0,0,null,null,null,1,0));
        assertThat(r.conversions().dialogStyle()).isEqualTo("敏捷调用者");
        assertThat(r.conversions().outputInputRatio()).isZero();
        assertThat(r.radar().getFirst().score()).isEqualTo(6);
        assertThat(r.evolution()).isEqualTo(new Evolution("初段","alias","近期",null,false,"2026-02",0,1));
        assertThat(r.moments().maxTokenRequest()).isNull();
        assertThat(r.moments().longestLatencyRequest()).isNull();
        assertThat(r.moments().earliestMorningCall()).isNull();
        assertThat(r.moments().latestNightCall().time()).isEqualTo("04:00");
    }

    private void insert(String values) throws Exception {
        try (var sql = session.getConnection().createStatement()) {
            sql.execute("INSERT INTO request_audit_log(account_id,create_time,request_model,status_code,total_tokens,"
                    + "first_token_ms,latency_ms,api_key_name,app_name,api_type) VALUES " + values);
        }
    }

    @Test void momentsOrderByClockThenTimestampAndExcludeOtherUsersPendingAndOtherYears() throws Exception {
        insert("""
            (5,'2026-01-02 04:58:02','a',200,100,0,60000,' A ','x',' responses '),
            (5,'2026-02-02 04:58:02','b',399,100,300,60000,'A','x','responses'),
            (5,'2026-12-31 00:59:10','c',400,1,1,90000,' ','B','openai_compatible'),
            (5,'2026-02-01 05:01:32','d',200,1,-1,-5,NULL,'B','openai_compatible'),
            (5,'2026-03-01 05:01:32','e',200,1,NULL,0,NULL,NULL,' '),
            (5,'2026-01-01 08:59:59','f',200,1,NULL,NULL,NULL,NULL,'custom'),
            (5,'2026-01-01 04:59:59','pending',0,999,1,999999,'hidden',NULL,'hidden'),
            (6,'2026-01-01 05:00:00','other',200,999,1,999999,'hidden',NULL,'hidden'),
            (5,'2025-12-31 05:00:00','past',200,999,1,999999,'hidden',NULL,'hidden'),
            (5,'2027-01-01 04:59:59','future',200,999,1,999999,'hidden',NULL,'hidden')
            """);
        var r = service.report(5);
        assertThat(r.moments().latestNightCall().model()).isEqualTo("b");
        assertThat(r.moments().earliestMorningCall().model()).isEqualTo("d");
        assertThat(r.moments().maxTokenRequest().model()).isEqualTo("a");
        assertThat(r.moments().longestLatencyRequest().model()).isEqualTo("a");
        assertThat(r.speed()).isEqualTo(new Speed(210000,4,0.1,300L,60000L,60000L,1,2));
        assertThat(r.arsenal().topApiKeys()).containsExactly(new ApiKey("A",2,33.3,200),
                new ApiKey("B",2,33.3,2),new ApiKey("默认密钥",2,33.3,2));
        assertThat(r.arsenal().apiTypes()).containsExactly(new ApiType("openai_compatible","OpenAI 兼容",2,33.3),
                new ApiType("responses","Responses API",2,33.3),new ApiType("chat_completions","Chat Completions",1,16.7),
                new ApiType("custom","custom",1,16.7));
    }

    @Test void percentileUsesZeroBasedFloorAndKeyLimitUsesWholeDenominator() throws Exception {
        var values = new StringJoiner(",");
        for (int i=1; i<=40; i++) {
            values.add("(5,'2026-05-01 08:00:00','a',200," + i + ",1," + i + ",'key" + i + "',NULL,NULL)");
        }
        insert(values.toString());
        var r = service.report(5);
        assertThat(r.speed().p50LatencyMs()).isEqualTo(21);
        assertThat(r.speed().p95LatencyMs()).isEqualTo(39);
        assertThat(r.arsenal().topApiKeys()).hasSize(5).allMatch(k -> k.requestShare()==2.5);
        assertThat(r.arsenal().topApiKeys()).extracting(ApiKey::name).containsExactly("key40","key39","key38","key37","key36");
        assertThat(r.moments().earliestMorningCall().time()).isEqualTo("08:00");
        assertThat(r.badges().getFirst().unlocked()).isFalse();
    }

    @Test void zeroErrorRunsResetOnMixedErrorDayAndMissingDayAndEvolutionSplitsActiveDates() throws Exception {
        insert("""
            (5,'2026-01-01 12:00:00','a',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-02 12:00:00','a',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-03 12:00:00','a',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-03 13:00:00','b',199,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-04 12:00:00','b',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-06 12:00:00','b',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-07 12:00:00','b',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-01-08 12:00:00','b',399,0,1,1,NULL,NULL,NULL)
            """);
        var r = service.report(5);
        assertThat(r.speed().bestZeroErrorStreakDays()).isEqualTo(3);
        assertThat(r.speed().errorRequests()).isEqualTo(1);
        assertThat(r.evolution()).isEqualTo(new Evolution("初段","a","近期","b",true,"2026-01",0,8));
    }

    @Test void oddMiddleMonthBelongsToEarlyPeriodAndTiesPreferEarlierMonthAndAlphabeticalModel() throws Exception {
        insert("""
            (5,'2026-01-01 12:00:00','z',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-05-01 12:00:00','a',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-10-01 12:00:00','c',200,0,1,1,NULL,NULL,NULL),
            (5,'2026-10-02 12:00:00','c',200,0,1,1,NULL,NULL,NULL),
            (6,'2026-01-01 12:00:00','z',200,100,1,1,NULL,NULL,NULL),
            (6,'2026-05-01 12:00:00','a',200,50,1,1,NULL,NULL,NULL),
            (6,'2026-05-02 12:00:00','a',200,50,1,1,NULL,NULL,NULL)
            """);
        assertThat(service.report(5).evolution()).isEqualTo(new Evolution("初段","a","近期","c",true,"2026-10",0,2));
        assertThat(service.report(6).evolution()).isEqualTo(new Evolution("初段","z","近期","a",true,"2026-01",100,1));
    }

    @ParameterizedTest
    @CsvSource({"15,工作日战神","16,全天候行者","34,全天候行者","35,周末极客"})
    void rhythmThresholds(int weekend, String tag) {
        var days = new ArrayList<>(ReportInsights.weekdays(List.of()));
        days.set(5,new Weekday(6,"周六",weekend,0));
        assertThat(ReportInsights.rhythm(days,100).rhythmTag()).isEqualTo(tag);
    }

    @ParameterizedTest
    @CsvSource({"15,长文洞察阅读者","16,均衡协作者","44,均衡协作者","45,高产创作引擎"})
    void conversionThresholds(long output, String style) {
        var s = new Summary(100+output,100,output,0,0,1,1,100,1,1,1,1,null,null,0,null,null,0,1);
        assertThat(ReportInsights.conversions(s).dialogStyle()).isEqualTo(style);
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void allTenBadgeBoundaries(boolean pass) {
        var s = new Summary(pass ? 100000000 : 99999999,0,0,100000,pass ? 40 : 39.99,40,40,100,
                pass ? 5 : 4,10,10,pass ? 7 : 6,null,null,0,null,null,0,1);
        var t = START.plusMinutes(pass ? 479 : 480);
        var morning = new Moment(t.toLocalDate(),pass ? "07:59" : "08:00",t,"m",1);
        var night = new Moment(START.toLocalDate(),"00:00",START,"m",1);
        var slow = new LatencyMoment(START.toLocalDate(),"00:00",START,"m",1,pass ? 60000 : 59999);
        var moments = new Moments(pass ? night : null,morning,null,slow);
        var speed = new Speed(0,0,0,pass ? 300L : 301L,null,null,0,0);
        var rhythm = new Rhythm(30,10,pass ? 25 : 24.9,"","");
        var badges = ReportInsights.badges(s,moments,speed,rhythm,pass);
        assertThat(badges).extracting(Badge::id).containsExactly("dawn_awakener","midnight_keeper","cache_alchemist",
                "star_collector","hundred_million_club","eternal_flame","flash_geek","deep_thinker","weekend_maker","sponsor_star");
        assertThat(badges).allMatch(b -> b.unlocked()==pass && !b.metricText().isBlank() && !b.condition().endsWith("。"));
        var below = new Summary(10000000,0,0,99999,40,36,36,100,1,1,1,1,null,null,0,null,null,0,1);
        var locked = ReportInsights.badges(below,moments,speed,new Rhythm(27,9,25,"",""),false);
        assertThat(locked.get(2).unlocked()).isFalse();
        assertThat(locked.get(8).unlocked()).isFalse();
        assertThat(ReportInsights.radar(below,0).getFirst().score()).isEqualTo(75);
        assertThat(ReportInsights.radar(s,0).getFirst().score()).isEqualTo(98);
    }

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
        for (String suffix : List.of("v2:user:1","v2:user:2","global-ranks")) {
            RBucket<String> bucket = mock(RBucket.class);
            when(client.<String>getBucket(prefix + suffix, StringCodec.INSTANCE)).thenReturn(bucket);
            when(bucket.get()).thenAnswer(i -> data.get(suffix));
            doAnswer(i -> data.put(suffix,i.getArgument(0))).when(bucket).set(anyString(),
                    eq(Duration.ofMinutes(suffix.startsWith("v2:user") ? 10 : 30)));
        }
        var audit = mock(AnnualReportMapper.class, delegatesToMapper());
        var reports = new AnnualReportService(accounts,audit,routes,authorization,new ReportCache(redis));
        var r = reports.report(1);
        assertThat(reports.report(1)).isEqualTo(r);
        assertThat(reports.report(2).account().id()).isEqualTo(2);
        assertThat(data).hasSize(3);
        verify(client, never()).getBucket(eq(prefix + "user:1"), any(StringCodec.class));
        verify(audit).keys(1,START,END);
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
                    "coverageEnd","account","hasActivity","heightMetric","city","summary","milestones","hourly","topModels","families","daily","monthly",
                    "monthlyFull","weekdays","rhythm","moments","speed","conversions","evolution","arsenal","radar","badges");
            assertThat(node.at("/moments/latestNightCall/time").asText()).isEqualTo("04:00");
            assertThat(node.at("/moments/latestNightCall/dateTime").asText()).isEqualTo("2026-02-01 04:00:00");
            assertThat(node.at("/moments/latestNightCall/date").asText()).isEqualTo("2026-02-01");
            assertThat(node.at("/moments/latestNightCall/latencyMs").isMissingNode()).isTrue();
            assertThat(node.at("/moments/longestLatencyRequest/latencyMs").longValue()).isEqualTo(60);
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
