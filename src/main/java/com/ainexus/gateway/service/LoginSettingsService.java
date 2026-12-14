package com.ainexus.gateway.service;

import com.ainexus.gateway.common.BizException;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.Set;

/** Login policy is independent of gateway controls and the GitHub Star API-key gate. */
@Service
@RequiredArgsConstructor
public class LoginSettingsService {
    private final JdbcTemplate jdbc;
    private final GithubStarGateService github;

    public Settings get() {
        return jdbc.queryForObject("SELECT * FROM console_login_setting WHERE id = 1", (rs, row) ->
                new Settings(rs.getBoolean("password_enabled"), rs.getBoolean("github_enabled"),
                        rs.getBoolean("cas_enabled"), rs.getString("cas_server_url"),
                        rs.getString("public_base_url"), rs.getBoolean("legacy_bound_github_only")));
    }

    public Settings update(Update request) {
        if (!request.passwordEnabled() && !request.githubEnabled() && !request.casEnabled()) {
            throw BizException.badRequest("no_login_method", "请至少启用一种登录方式");
        }
        if (request.githubEnabled()) github.requireOAuth(github.settings());
        String server = request.casEnabled() ? baseUrl(request.casServerUrl(), false) : null;
        String origin = request.casEnabled() ? baseUrl(request.publicBaseUrl(), true) : null;
        jdbc.update("""
                UPDATE console_login_setting SET password_enabled = ?, github_enabled = ?, cas_enabled = ?,
                    cas_server_url = COALESCE(?, cas_server_url), public_base_url = COALESCE(?, public_base_url),
                    legacy_bound_github_only = 0 WHERE id = 1
                """, request.passwordEnabled(), request.githubEnabled(), request.casEnabled(), server, origin);
        return get();
    }

    public void requireGithub() {
        if (!get().githubEnabled()) {
            throw BizException.forbidden("github_login_disabled", "已关闭 GitHub 登录");
        }
    }

    public Settings requireCas() {
        Settings settings = get();
        if (!settings.casEnabled()) {
            throw BizException.forbidden("cas_login_disabled", "已关闭统一认证登录");
        }
        return settings;
    }

    private String baseUrl(String value, boolean origin) {
        String url = value == null ? "" : value.trim().replaceAll("/+$", "");
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            boolean local = host != null && Set.of("localhost", "127.0.0.1", "[::1]").contains(host);
            if (uri.toASCIIString().length() <= 512 && host != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535
                    && (!origin || uri.getRawPath().isEmpty())
                    && ("https".equalsIgnoreCase(uri.getScheme()) || (local && "http".equalsIgnoreCase(uri.getScheme())))) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException ignored) {
            // Report the field name without reflecting the submitted URL.
        }
        throw BizException.badRequest("invalid_cas_url", origin
                ? "请填写有效的 AiNexus HTTPS 根地址，不含路径、参数或片段"
                : "请填写有效的 CAS 服务 HTTPS 地址，不含参数或片段");
    }

    public record Update(@NotNull Boolean passwordEnabled, @NotNull Boolean githubEnabled,
                         @NotNull Boolean casEnabled, String casServerUrl, String publicBaseUrl) {}
    public record Settings(boolean passwordEnabled, boolean githubEnabled, boolean casEnabled,
                           String casServerUrl, String publicBaseUrl, boolean legacyBoundGithubOnly) {}
}
