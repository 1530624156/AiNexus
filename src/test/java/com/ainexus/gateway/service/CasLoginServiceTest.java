package com.ainexus.gateway.service;

import com.ainexus.gateway.admin.ConsoleAccountService;
import com.ainexus.gateway.auth.ConsoleSessionService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.controller.CasLoginController;
import com.ainexus.gateway.entity.Account;
import com.sun.net.httpserver.HttpServer;
import okhttp3.HttpUrl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CasLoginServiceTest {
    private static final String SUCCESS = """
            <cas:serviceResponse xmlns:cas="http://www.yale.edu/tp/cas">
              <cas:authenticationSuccess><cas:user>alice</cas:user></cas:authenticationSuccess>
            </cas:serviceResponse>
            """;
    private final ConsoleAccountService accounts = mock(ConsoleAccountService.class);
    private final LoginSettingsService settings = mock(LoginSettingsService.class);
    private final ConsoleSessionService sessions = mock(ConsoleSessionService.class);
    private final CasLoginService cas = new CasLoginService(accounts);
    private final CasLoginController controller = new CasLoginController(settings, cas, sessions);
    private final AtomicReference<HttpUrl> validation = new AtomicReference<>();
    private HttpServer server;
    private LoginSettingsService.Settings config;

    @BeforeEach
    void startCas() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String origin = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/cas/serviceValidate", exchange -> {
            validation.set(HttpUrl.get(origin + exchange.getRequestURI()));
            byte[] bytes = SUCCESS.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        config = new LoginSettingsService.Settings(true, true, true, origin + "/cas", "https://ai.example.com", false);
        when(settings.requireCas()).thenReturn(config);
    }

    @AfterEach void stopCas() { server.stop(0); }

    @Test void callbackUsesSameServiceAndIssuesLocalSession() throws Exception {
        var response = new MockHttpServletResponse();
        HttpUrl login = HttpUrl.get(controller.authorize(response).authorizationUrl());
        assertEquals("/cas/login", login.encodedPath());
        String service = login.queryParameter("service");
        String state = HttpUrl.get(service).queryParameter("state");
        assertEquals("https://ai.example.com/api/auth/cas/callback?state=" + state, service);
        String cookie = response.getHeader("Set-Cookie");
        assertTrue(cookie.contains("ainexus_cas_state=" + state));
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("Secure") && cookie.contains("SameSite=Lax"));
        Account alice = account("alice", "USER", 1);
        when(accounts.findByUsername("alice")).thenReturn(alice);
        when(sessions.issue(alice)).thenReturn("signed.token");
        var callback = new MockHttpServletResponse();
        controller.callback("ST-a+b&c", state, state, callback);
        assertEquals(service, validation.get().queryParameter("service"));
        assertEquals("ST-a+b&c", validation.get().queryParameter("ticket"));
        assertTrue(callback.getHeader("Set-Cookie").contains("Max-Age=0"));
        assertEquals("/#cas_login=success", callback.getRedirectedUrl());
        String handoff = callback.getHeaders("Set-Cookie").getLast();
        assertTrue(handoff.contains("ainexus_cas_session=signed.token") && handoff.contains("SameSite=Strict")
                && handoff.contains("HttpOnly") && handoff.contains("Max-Age=60"));
        when(sessions.verify("signed.token")).thenReturn(new ConsoleSessionService.SessionAccount(1L, "alice", "USER"));
        var exchange = new MockHttpServletResponse();
        assertEquals("signed.token", controller.session("signed.token", exchange).token());
        assertTrue(exchange.getHeader("Set-Cookie").contains("Max-Age=0"));
        assertThrows(BizException.class, () -> controller.session(null, new MockHttpServletResponse()));
    }

    @Test void rejectsMismatchedStateAndDisabledCallbackBeforeContactingCas() throws Exception {
        var response = new MockHttpServletResponse();
        controller.callback("ST-1", "different", "expected", response);
        assertTrue(response.getRedirectedUrl().startsWith("/#cas_login_error="));
        when(settings.requireCas()).thenThrow(BizException.forbidden("cas_login_disabled", "disabled"));
        response = new MockHttpServletResponse();
        controller.callback("ST-1", "state", "state", response);
        assertEquals("/#cas_login_error=disabled", response.getRedirectedUrl());
        assertNull(validation.get());
        verifyNoInteractions(accounts, sessions);
    }

    @Test void rejectsMissingDisabledAdminOrInexactAccounts() {
        when(accounts.findByUsername("alice")).thenReturn(null, account("alice", "USER", 0),
                account("alice", "ADMIN", 1), account("Alice", "USER", 1));
        for (int i = 0; i < 4; i++) {
            var error = assertThrows(BizException.class, () -> cas.authenticate(config, "state", "ST-1"));
            assertEquals("cas_account_unavailable", error.getCode());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<cas:authenticationFailure code='INVALID_TICKET'>no</cas:authenticationFailure>",
            "<cas:authenticationSuccess><cas:user>a</cas:user><cas:user>b</cas:user></cas:authenticationSuccess>",
            "<cas:authenticationSuccess><cas:attributes><cas:user>a</cas:user></cas:attributes></cas:authenticationSuccess>",
            "<cas:authenticationSuccess><cas:user> </cas:user></cas:authenticationSuccess>",
            "<cas:authenticationSuccess><cas:user>a</cas:user></cas:authenticationSuccess><cas:authenticationFailure/>",
            "<broken"
    })
    void rejectsInvalidResponses(String inner) {
        String xml = "<cas:serviceResponse xmlns:cas='http://www.yale.edu/tp/cas'>" + inner + "</cas:serviceResponse>";
        assertThrows(BizException.class, () -> CasLoginService.parseUser(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void rejectsDoctypeAndForeignNamespace() {
        for (String xml : new String[]{"<!DOCTYPE cas:serviceResponse>" + SUCCESS, SUCCESS.replace("www.yale.edu", "example.com")}) {
            assertThrows(BizException.class, () -> CasLoginService.parseUser(xml.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private Account account(String name, String role, int status) {
        Account account = new Account();
        account.setUsername(name);
        account.setRole(role);
        account.setStatus(status);
        return account;
    }
}
