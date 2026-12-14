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
import java.util.UUID;

@RestController
@RequestMapping("/api/auth/cas")
@RequiredArgsConstructor
public class CasLoginController {
    private static final String STATE_COOKIE = "ainexus_cas_state";
    private static final String SESSION_COOKIE = "ainexus_cas_session";
    private final LoginSettingsService settings;
    private final CasLoginService cas;
    private final ConsoleSessionService sessions;

    @GetMapping("/authorize")
    public Authorize authorize(HttpServletResponse response) {
        var config = settings.requireCas();
        String state = UUID.randomUUID().toString();
        setCookie(response, config, STATE_COOKIE, state, 600);
        return new Authorize(cas.loginUrl(config, state));
    }

    @GetMapping("/callback")
    public void callback(@RequestParam(required = false) String ticket, @RequestParam(required = false) String state,
                         @CookieValue(value = STATE_COOKIE, required = false) String expected,
                         HttpServletResponse response) throws IOException {
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        try {
            var config = settings.requireCas();
            if (expected == null || !expected.equals(state) || !state.matches("[a-f0-9-]{36}")) {
                throw BizException.badRequest("invalid_cas_state", "统一认证状态无效或已过期，请重新登录");
            }
            setCookie(response, config, STATE_COOKIE, "", 0);
            Account account = cas.authenticate(config, state, ticket);
            // Transfer the session to the SPA without exposing a bearer token in the redirect URL.
            setCookie(response, config, SESSION_COOKIE, sessions.issue(account), 60);
            response.sendRedirect("/#cas_login=success");
        } catch (BizException e) {
            response.sendRedirect("/#cas_login_error=" + URLEncoder.encode(e.getMessage(), StandardCharsets.UTF_8));
        }
    }

    @PostMapping("/session")
    public ConsoleAuthController.LoginResponse session(@CookieValue(value = SESSION_COOKIE, required = false) String token,
                                                       HttpServletResponse response) {
        var config = settings.requireCas();
        setCookie(response, config, SESSION_COOKIE, "", 0);
        var account = token == null ? null : sessions.verify(token);
        if (account == null || !"USER".equals(account.role())) {
            throw BizException.unauthorized("invalid_cas_session", "统一认证会话已过期，请重新登录");
        }
        return new ConsoleAuthController.LoginResponse(token, account.username(), account.role());
    }

    private void setCookie(HttpServletResponse response, LoginSettingsService.Settings config,
                           String name, String value, int seconds) {
        boolean state = STATE_COOKIE.equals(name);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value)
                .path(state ? "/api/auth/cas/callback" : "/api/auth/cas/session")
                .httpOnly(true).sameSite(state ? "Lax" : "Strict")
                .secure("https".equalsIgnoreCase(URI.create(config.publicBaseUrl()).getScheme()))
                .maxAge(seconds).build().toString());
    }

    public record Authorize(String authorizationUrl) {}
}
