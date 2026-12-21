package com.ainexus.gateway.controller;

import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.common.UsageTimeRange;
import com.ainexus.gateway.entity.Account;
import com.ainexus.gateway.entity.Token;
import com.ainexus.gateway.mapper.AccountMapper;
import com.ainexus.gateway.mapper.RequestAuditLogMapper;
import com.ainexus.gateway.mapper.TokenMapper;
import com.ainexus.gateway.service.GatewayRuntimeSettingsService;
import com.ainexus.gateway.service.ModelAuthorizationService;
import com.ainexus.gateway.service.RouteCacheService;
import com.ainexus.gateway.service.UserQuotaService;
import com.ainexus.gateway.service.GithubStarGateService;
import com.ainexus.gateway.service.DailyTokenActivityService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Self-service USER portal: authorized models, own API keys, usage and quota. */
@RestController
@RequestMapping("/api/console")
@RequiredArgsConstructor
public class UserPortalController {
    private static final ZoneId AUDIT_ZONE = ZoneId.of("Asia/Shanghai");
    private final RouteCacheService routeCacheService;
    private final AccountMapper accountMapper;
    private final TokenMapper tokenMapper;
    private final RequestAuditLogMapper requestAuditLogMapper;
    private final ModelAuthorizationService modelAuthorizationService;
    private final GatewayRuntimeSettingsService settingsService;
    private final UserQuotaService userQuotaService;
    private final GithubStarGateService githubStarGateService;
    private final DailyTokenActivityService dailyTokenActivityService;

    @GetMapping("/profile")
    public ProfileView profile(HttpServletRequest request) {
        Account account = currentUserAccount(request);
        return new ProfileView(account.getUsername(), account.getEmail());
    }

    @PatchMapping("/profile")
    public ProfileView updateProfile(HttpServletRequest request, @Valid @RequestBody ProfileUpdateRequest body) {
        Account account = currentUserAccount(request);
        account.setEmail(body.email().trim());
        accountMapper.updateById(account);
        return new ProfileView(account.getUsername(), account.getEmail());
    }

    @GetMapping("/models")
    public ModelCatalog models(HttpServletRequest request) {
        ConsoleSessionService.SessionAccount account = account(request);
        List<String> models = "ADMIN".equals(account.role()) ? routeCacheService.getAvailableModels() : routeCacheService.getAvailableModels().stream()
                .filter(modelAuthorizationService.authorizedModels(account.id())::contains).toList();
        GatewayRuntimeSettingsService.Settings settings = settingsService.get();
        return new ModelCatalog(settings.accessUrl(), settings.accessUrls(), models);
    }

    @GetMapping("/api-keys")
    public List<ApiKeyView> keys(HttpServletRequest request) {
        Long accountId = account(request).id();
        return tokenMapper.selectList(new LambdaQueryWrapper<Token>().eq(Token::getAccountId, accountId).orderByDesc(Token::getId))
                .stream().map(token -> new ApiKeyView(token.getId(), token.getAppName(), mask(token.getToken()), token.getStatus(), token.getRemark(), token.getCreateTime())).toList();
    }

    @PostMapping("/api-keys")
    public ApiKeyCreated createKey(HttpServletRequest request, @RequestBody(required = false) Map<String, String> body) {
        ConsoleSessionService.SessionAccount account = account(request);
        if ("USER".equals(account.role())) githubStarGateService.verifyForKeyCreation(account.id());
        Token token = new Token(); token.setAccountId(account.id()); token.setAppName("user-" + account.id() + "-" + randomKey().substring(0, 8));
        token.setToken("sk-ainexus-" + randomKey()); token.setStatus(1); token.setRemark(body == null ? null : body.get("remark"));
        tokenMapper.insert(token); routeCacheService.refresh();
        return new ApiKeyCreated(token.getId(), token.getToken(), token.getRemark());
    }

    @PatchMapping("/api-keys/{id}/status")
    public void updateKeyStatus(HttpServletRequest request, @PathVariable Long id, @RequestBody KeyStatusRequest body) {
        ConsoleSessionService.SessionAccount account = account(request);
        Token token = tokenMapper.selectById(id);
        if (token == null || !account.id().equals(token.getAccountId())) return;
        if (body.status() == 1 && "USER".equals(account.role())) githubStarGateService.verifyForKeyCreation(account.id());
        token.setStatus(body.status() == 1 ? 1 : 0);
        tokenMapper.updateById(token);
        routeCacheService.refresh();
    }

    @DeleteMapping("/api-keys/{id}")
    public void deleteKey(HttpServletRequest request, @PathVariable Long id) {
        Token token = tokenMapper.selectById(id);
        if (token != null && account(request).id().equals(token.getAccountId())) { tokenMapper.deleteById(id); routeCacheService.refresh(); }
    }

    @GetMapping("/usage/models")
    public List<RequestAuditLogMapper.ModelUsage> modelUsage(HttpServletRequest request,
                                                            @RequestParam(defaultValue = "today") String range,
                                                            @RequestParam(required = false) LocalDate startDate,
                                                            @RequestParam(required = false) LocalDate endDate) {
        UsageTimeRange window = accountWindow(range, startDate, endDate);
        return requestAuditLogMapper.modelUsageByKey(account(request).id(), window.start(), window.end());
    }

    @GetMapping("/usage")
    public UsageView usage(HttpServletRequest request,
                           @RequestParam(required = false) String apiKey,
                           @RequestParam(required = false) String model,
                           @RequestParam(defaultValue = "all") String range,
                           @RequestParam(required = false) LocalDate startDate,
                           @RequestParam(required = false) LocalDate endDate) {
        Long accountId = account(request).id();
        UsageTimeRange window = accountWindow(range, startDate, endDate);
        var totals = requestAuditLogMapper.accountUsage(accountId, apiKey, model, window.start(), window.end());
        List<String> apiKeys = tokenMapper.selectList(new LambdaQueryWrapper<Token>()
                        .select(Token::getAppName).eq(Token::getAccountId, accountId))
                .stream().map(Token::getAppName).toList();
        return new UsageView(totals.requests(), totals.errors(), totals.inputTokens(), totals.outputTokens(),
                totals.totalTokens(), totals.cacheTokens(), cacheHitRate(totals.inputTokens(), totals.cacheTokens()),
                apiKeys, requestAuditLogMapper.accountModels(accountId), userQuotaService.quotas(accountId));
    }

    @GetMapping("/token-activity")
    public DailyTokenActivityService.Activity tokenActivity(HttpServletRequest request,
                                                            @RequestParam(required = false) String apiKey,
                                                            @RequestParam(required = false) String model,
                                                            @RequestParam(defaultValue = "all") String range,
                                                            @RequestParam(required = false) LocalDate startDate,
                                                            @RequestParam(required = false) LocalDate endDate) {
        var filter = DailyTokenActivityService.Filter.account(account(request).id(), apiKey, model);
        if ("all".equals(range)) {
            // Preserve the original 52-week calendar and its optional historical end date.
            return dailyTokenActivityService.activity(filter, endDate == null ? LocalDate.now(AUDIT_ZONE) : endDate);
        }
        UsageTimeRange window = accountWindow(range, startDate, endDate);
        return dailyTokenActivityService.activityBetween(filter, window.start(), window.end());
    }

    private UsageTimeRange accountWindow(String range, LocalDate startDate, LocalDate endDate) {
        return "all".equals(range) ? new UsageTimeRange(null, null)
                : UsageTimeRange.resolve(range, startDate, endDate, LocalDateTime.now(AUDIT_ZONE));
    }

    private double cacheHitRate(long inputTokens, long cacheTokens) { long totalPromptTokens = inputTokens + cacheTokens; return totalPromptTokens <= 0 ? 0D : Math.round(cacheTokens * 10_000D / totalPromptTokens) / 100D; }
    private ConsoleSessionService.SessionAccount account(HttpServletRequest request) { return (ConsoleSessionService.SessionAccount) request.getAttribute(ConsoleAuthInterceptor.ATTRIBUTE); }
    private Account currentUserAccount(HttpServletRequest request) {
        Account account = accountMapper.selectById(account(request).id());
        if (account == null || !"USER".equals(account.getRole())) {
            throw BizException.forbidden("user_role_required", "User role is required");
        }
        return account;
    }
    private String mask(String value) { return value.length() < 10 ? "********" : value.substring(0, 7) + "****" + value.substring(value.length() - 4); }
    private String randomKey() { byte[] bytes = new byte[24]; new SecureRandom().nextBytes(bytes); return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    public record ProfileUpdateRequest(@NotBlank @Email String email) { }
    public record ProfileView(String username, String email) { }
    public record ModelCatalog(String baseUrl, List<GatewayRuntimeSettingsService.AccessUrl> accessUrls, List<String> models) { }
    public record ApiKeyView(Long id, String appName, String tokenMasked, Integer status, String remark, Object createTime) { }
    public record ApiKeyCreated(Long id, String token, String remark) { }
    public record KeyStatusRequest(Integer status) { }
    public record QuotaView(String userGroup, String period, long quota, long used, Long remaining) { }
    public record UsageView(long requests, long errors, long inputTokens, long outputTokens, long totalTokens, long cacheTokens, double cacheHitRate, List<String> apiKeys, List<String> models, List<UserQuotaService.Quota> quotas) { }
}
