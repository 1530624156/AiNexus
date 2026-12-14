package com.ainexus.gateway.controller;

import com.ainexus.gateway.admin.ConsoleAccountService;
import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.entity.Account;
import com.ainexus.gateway.service.GithubStarGateService;
import com.ainexus.gateway.service.LoginSettingsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class ConsoleAuthController {
    private final ConsoleAccountService accountService;
    private final ConsoleSessionService sessionService;
    private final LoginSettingsService settingsService;
    private final GithubStarGateService githubStarGateService;

    @GetMapping("/login-options")
    public LoginOptions loginOptions() {
        var settings = settingsService.get();
        return new LoginOptions(settings.passwordEnabled(), settings.githubEnabled(), settings.casEnabled(),
                settings.legacyBoundGithubOnly());
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        Account account = accountService.findByUsername(request.username().trim());
        boolean admin = account != null && "ADMIN".equals(account.getRole());
        var policy = admin ? null : settingsService.get();
        if (policy != null && !policy.passwordEnabled()) {
            throw BizException.forbidden("password_login_disabled", "已关闭账号密码登录，请使用其他登录方式");
        }
        if (account == null || account.getStatus() == null || account.getStatus() != 1
                || !accountService.matches(request.password(), account.getPasswordHash())) {
            throw BizException.unauthorized("invalid_login", "用户名或密码错误");
        }
        // Only disclose a legacy GitHub binding after the password has been verified.
        if (policy != null && policy.legacyBoundGithubOnly() && githubStarGateService.hasBinding(account.getId())) {
            throw BizException.forbidden("github_login_required", "该账号已绑定 GitHub，请使用 GitHub 登录");
        }
        return new LoginResponse(sessionService.issue(account), account.getUsername(), account.getRole());
    }

    /**
     * Silently renews a console session when the presented signed token belongs
     * to an account with a still-valid GitHub OAuth refresh authorization.
     */
    @PostMapping("/renew")
    public LoginResponse renew(jakarta.servlet.http.HttpServletRequest request) {
        settingsService.requireGithub();
        String authorization = request.getHeader(ConsoleAuthInterceptor.HEADER);
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw BizException.unauthorized("console_login_required", "Console login is required");
        }
        ConsoleSessionService.SessionAccount account = sessionService.verifyIgnoringExpiry(authorization.substring(7));
        if (account == null) {
            throw BizException.unauthorized("invalid_console_session", "Console session is invalid");
        }
        Account renewed = githubStarGateService.renewConsoleSession(account.id());
        if (renewed == null) {
            throw BizException.unauthorized("github_session_renewal_unavailable", "GitHub session renewal is unavailable");
        }
        return new LoginResponse(sessionService.issue(renewed), renewed.getUsername(), renewed.getRole());
    }

    @GetMapping("/me")
    public AccountView me(jakarta.servlet.http.HttpServletRequest request) {
        Object value = request.getAttribute(ConsoleAuthInterceptor.ATTRIBUTE);
        if (!(value instanceof ConsoleSessionService.SessionAccount account)) {
            throw BizException.unauthorized("console_login_required", "Console login is required");
        }
        return new AccountView(account.id(), account.username(), account.role());
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) { }
    public record LoginResponse(String token, String username, String role) { }
    public record LoginOptions(boolean passwordEnabled, boolean githubEnabled, boolean casEnabled,
                               boolean legacyBoundGithubOnly) { }
    public record AccountView(Long id, String username, String role) { }
}
