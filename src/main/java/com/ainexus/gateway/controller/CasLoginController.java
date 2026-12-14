package com.ainexus.gateway.controller;

import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.entity.Account;
import com.ainexus.gateway.service.CasLoginService;
import com.ainexus.gateway.service.LoginSettingsService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/auth/cas")
@RequiredArgsConstructor
public class CasLoginController {
    private static final String PENDING_COOKIE = "ainexus_cas_pending";
    private static final String SESSION_COOKIE = "ainexus_cas_session";
    private final LoginSettingsService settings;
    private final CasLoginService cas;
    private final ConsoleSessionService sessions;

    @GetMapping("/authorize")
    public Authorize authorize(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return new Authorize(startLogin(settings.requireCas(), response));
    }

    private String startLogin(LoginSettingsService.Settings config, HttpServletResponse response) {
        // Both entry points must work without a prior visit to the SPA or a dynamic service URL.
        setPendingCookie(response, config, true);
        return cas.loginUrl(config);
    }

    @GetMapping("/callback")
    public void callback(@RequestParam(required = false) String ticket,
                         @CookieValue(value = PENDING_COOKIE, required = false) String pending,
                         HttpServletResponse response) throws IOException {
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        try {
            var config = settings.requireCas();
            if (ticket == null || ticket.isBlank()) {
                response.sendRedirect(startLogin(config, response));
                return;
            }
            if (!"1".equals(pending)) {
                throw BizException.unauthorized("cas_login_not_started", "请重新发起统一认证登录");
            }
            setPendingCookie(response, config, false);
            Account account = cas.authenticate(config, ticket);
            // Transfer the session to the SPA without exposing a bearer token in the redirect URL.
            setSessionCookie(response, config, sessions.issue(account), 60);
            response.sendRedirect("/#cas_login=success");
        } catch (BizException e) {
            response.sendRedirect("/#cas_login_error=" + URLEncoder.encode(e.getMessage(), StandardCharsets.UTF_8));
        }
    }

    private void setPendingCookie(HttpServletResponse response, LoginSettingsService.Settings config, boolean pending) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(PENDING_COOKIE, pending ? "1" : "")
                .path("/api/auth/cas/callback").httpOnly(true).sameSite("Lax")
                .secure("https".equalsIgnoreCase(URI.create(config.publicBaseUrl()).getScheme()))
                .maxAge(pending ? 600 : 0).build().toString());
    }

    @PostMapping("/session")
    public ConsoleAuthController.LoginResponse session(@CookieValue(value = SESSION_COOKIE, required = false) String token,
                                                       HttpServletResponse response) {
        var config = settings.requireCas();
        setSessionCookie(response, config, "", 0);
        var account = token == null ? null : sessions.verify(token);
        if (account == null || !"USER".equals(account.role())) {
            throw BizException.unauthorized("invalid_cas_session", "统一认证会话已过期，请重新登录");
        }
        return new ConsoleAuthController.LoginResponse(token, account.username(), account.role());
    }

    private void setSessionCookie(HttpServletResponse response, LoginSettingsService.Settings config,
                                  String value, int seconds) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SESSION_COOKIE, value)
                .path("/api/auth/cas/session").httpOnly(true).sameSite("Strict")
                .secure("https".equalsIgnoreCase(URI.create(config.publicBaseUrl()).getScheme()))
                .maxAge(seconds).build().toString());
    }

    public record Authorize(String authorizationUrl) {}
}
