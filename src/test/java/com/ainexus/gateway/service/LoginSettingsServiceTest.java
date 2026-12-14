package com.ainexus.gateway.service;

import com.ainexus.gateway.admin.ConsoleAccountService;
import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.controller.ConsoleAuthController;
import com.ainexus.gateway.controller.UserGithubController;
import com.ainexus.gateway.entity.Account;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoginSettingsServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final GithubStarGateService github = mock(GithubStarGateService.class);
    private final LoginSettingsService settings = spy(new LoginSettingsService(jdbc, github));
    private final ConsoleAccountService accounts = mock(ConsoleAccountService.class);
    private final ConsoleSessionService sessions = mock(ConsoleSessionService.class);
    private final ConsoleAuthController auth = new ConsoleAuthController(accounts, sessions, settings, github);

    @Test void boundUsersCanUsePasswordsAlongsideGithubAndCasAfterMigrationSave() {
        Account account = new Account();
        account.setId(1L);
        account.setRole("USER");
        account.setStatus(1);
        account.setPasswordHash("hash");
        when(accounts.findByUsername("alice")).thenReturn(account);
        when(accounts.matches("password", "hash")).thenReturn(true);
        when(sessions.issue(account)).thenReturn("signed");
        when(github.hasBinding(1L)).thenReturn(true);
        var request = new ConsoleAuthController.LoginRequest("alice", "password");
        doReturn(new LoginSettingsService.Settings(true, true, false, "", "", true)).when(settings).get();
        var wrong = new ConsoleAuthController.LoginRequest("alice", "incorrect");
        assertEquals("invalid_login", assertThrows(BizException.class, () -> auth.login(wrong)).getCode());
        assertEquals("github_login_required", assertThrows(BizException.class, () -> auth.login(request)).getCode());
        doReturn(new LoginSettingsService.Settings(true, true, true, "https://sso/cas", "https://ai", false)).when(settings).get();
        assertEquals("signed", auth.login(request).token());
        assertEquals(new ConsoleAuthController.LoginOptions(true, true, true, false), auth.loginOptions());
        verify(github, times(1)).hasBinding(1L);
    }

    @Test void passwordSwitchAppliesToAllOrdinaryUsersButAdminCanRecover() {
        doReturn(new LoginSettingsService.Settings(false, false, true, "https://sso/cas", "https://ai", false)).when(settings).get();
        Account account = new Account();
        account.setRole("USER");
        account.setStatus(1);
        account.setPasswordHash("hash");
        when(accounts.findByUsername("tester")).thenReturn(account);
        when(accounts.matches("password", "hash")).thenReturn(true);
        var request = new ConsoleAuthController.LoginRequest("tester", "password");
        assertEquals("password_login_disabled", assertThrows(BizException.class, () -> auth.login(request)).getCode());
        verify(accounts, never()).matches(any(), any());
        account.setRole("ADMIN");
        assertEquals("ADMIN", auth.login(request).role());
        verifyNoInteractions(github);
    }

    @Test void disabledProvidersCannotIssueOrRenewSessionsButGithubBindingStillWorks() throws Exception {
        doReturn(new LoginSettingsService.Settings(true, false, false, "", "", false)).when(settings).get();
        var controller = new UserGithubController(github, sessions, settings);
        assertThrows(BizException.class, controller::loginAuthorize);
        assertThrows(BizException.class, () -> auth.renew(new MockHttpServletRequest()));
        assertThrows(BizException.class, settings::requireCas);
        when(github.isLoginState("login")).thenReturn(true);
        var response = new MockHttpServletResponse();
        controller.callback("code", "login", response);
        assertTrue(response.getRedirectedUrl().startsWith("/#github_login_error="));
        verify(github, never()).loginFromCallback(any(), any());
        controller.callback("code", "bind", new MockHttpServletResponse());
        verify(github).bindFromCallback("code", "bind");
        verifyNoInteractions(sessions);
    }

    @Test void rejectsAllOffAndInvalidCasUrlsBeforeWriting() {
        assertThrows(BizException.class, () -> settings.update(new LoginSettingsService.Update(false, false, false, "", "")));
        for (String url : new String[]{"", "http://sso.example.com", "https://user@sso.example.com", "https://sso/?q=1", "https://sso/#fragment"}) {
            assertThrows(BizException.class, () -> settings.update(new LoginSettingsService.Update(false, false, true, url, "https://ai")));
        }
        assertThrows(BizException.class, () -> settings.update(new LoginSettingsService.Update(false, false, true, "https://sso", "https://ai/path")));
        verifyNoInteractions(jdbc);
    }

    @Test void savesIndependentSwitchesAndClearsLegacyPolicy() {
        doReturn(new LoginSettingsService.Settings(true, true, true, "https://sso/cas", "https://ai", false)).when(settings).get();
        settings.update(new LoginSettingsService.Update(true, true, true, " https://sso/cas/ ", "https://ai/"));
        verify(jdbc).update(contains("legacy_bound_github_only = 0"), eq(true), eq(true), eq(true), eq("https://sso/cas"), eq("https://ai"));
    }
}
