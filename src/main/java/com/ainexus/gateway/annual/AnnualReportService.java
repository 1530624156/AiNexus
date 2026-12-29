package com.ainexus.gateway.annual;

import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.entity.Account;
import com.ainexus.gateway.mapper.AccountMapper;
import com.ainexus.gateway.mapper.AnnualReportMapper;
import com.ainexus.gateway.service.ModelAuthorizationService;
import com.ainexus.gateway.service.RouteCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import static com.ainexus.gateway.annual.AnnualReport.Profile;

@Service
@RequiredArgsConstructor
public class AnnualReportService {
    static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 0, 0);
    static final LocalDateTime END = START.plusYears(1);
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final AccountMapper accounts;
    private final AnnualReportMapper mapper;
    private final RouteCacheService routes;
    private final ModelAuthorizationService authorization;
    private final ReportCache cache;

    public AnnualReport report(long id) {
        return cache.user(id, () -> generate(id, LocalDateTime.now(ZONE).withNano(0)));
    }

    AnnualReport generate(long id, LocalDateTime now) {
        Account account = accounts.selectById(id);
        if (account == null) throw BizException.unauthorized("invalid_console_session", "Account unavailable");
        LocalDateTime through = now.isBefore(END) ? now : END.minusSeconds(1);
        LocalDateTime created = account.getCreateTime();
        long days = created == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(created.toLocalDate(), through.toLocalDate()) + 1);
        Profile profile = new Profile(id, account.getUsername(), created, days, visibleCount(account), sponsored(id));
        var slices = mapper.slices(id, START, END);
        var hours = mapper.hours(id, START, END);
        var stats = mapper.stats(id, START, END);
        Ranks ranks = cache.ranks(() -> Ranks.from(mapper.ranks(START, END)));
        var details = slices.isEmpty() ? ReportDetails.EMPTY : ReportDetails.load(mapper, id, stats.samples());
        return new ReportActivity(slices).build(now, through, profile, hours, stats, ranks, details);
    }

    private int visibleCount(Account account) {
        try {
            var models = routes.getAvailableModels();
            if ("ADMIN".equals(account.getRole())) return models.size();
            Set<String> allowed = authorization.authorizedModels(account.getId());
            return (int) models.stream().filter(allowed::contains).count();
        } catch (RuntimeException unavailable) {
            return 0;
        }
    }

    private boolean sponsored(long id) {
        try {
            return mapper.sponsored(id);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
