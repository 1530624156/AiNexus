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
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CasLoginServiceTest {
    private static final String SUCCESS = """
            <cas:serviceResponse xmlns:cas="http://www.yale.edu/tp/cas">
              <cas:authenticationSuccess><cas:user>alice</cas:user></cas:authenticationSuccess>
            </cas:serviceResponse>
            """;
    private static final String FAILURE = """
            <cas:serviceResponse xmlns:cas="http://www.yale.edu/tp/cas">
              <cas:authenticationFailure code="INVALID_TICKET">expired</cas:authenticationFailure>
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
            String result = "ST-expired".equals(validation.get().queryParameter("ticket")) ? FAILURE : SUCCESS;
            byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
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
        assertEquals("https://ai.example.com/api/auth/cas/callback", service);
        assertEquals(Set.of("service"), login.queryParameterNames());
        assertTrue(response.getHeader("Set-Cookie").startsWith("ainexus_cas_pending=1;"));
        Account alice = account("alice", "USER", 1);
        when(accounts.findByUsername("alice")).thenReturn(alice);
        when(sessions.issue(alice)).thenReturn("signed.token");
        var callback = new MockHttpServletResponse();
        controller.callback("ST-a+b&c", "1", callback);
        assertEquals(Set.of("service", "ticket"), validation.get().queryParameterNames());
        assertEquals(service, validation.get().queryParameter("service"));
        assertEquals("ST-a+b&c", validation.get().queryParameter("ticket"));
        assertEquals("/#cas_login=success", callback.getRedirectedUrl());
        assertTrue(callback.getHeader("Set-Cookie").contains("Max-Age=0"));
        String handoff = callback.getHeaders("Set-Cookie").getLast();
        assertTrue(handoff.contains("ainexus_cas_session=signed.token") && handoff.contains("SameSite=Strict")
                && handoff.contains("HttpOnly") && handoff.contains("Secure") && handoff.contains("Max-Age=60"));
        when(sessions.verify("signed.token")).thenReturn(new ConsoleSessionService.SessionAccount(1L, "alice", "USER"));
        var exchange = new MockHttpServletResponse();
        assertEquals("signed.token", controller.session("signed.token", exchange).token());
        assertTrue(exchange.getHeader("Set-Cookie").contains("Max-Age=0"));
        assertThrows(BizException.class, () -> controller.session(null, new MockHttpServletResponse()));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void missingOrBlankTicketRedirectsToCasLogin(String ticket) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var request = get("/api/auth/cas/callback");
        if (ticket != null) request.param("ticket", ticket);
        var response = mvc.perform(request).andExpect(status().isFound()).andReturn().getResponse();
        assertEquals(cas.loginUrl(config), response.getRedirectedUrl());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        String cookie = response.getHeader("Set-Cookie");
        assertTrue(cookie.startsWith("ainexus_cas_pending=1;") && cookie.contains("Path=/api/auth/cas/callback")
                && cookie.contains("SameSite=Lax") && cookie.contains("HttpOnly") && cookie.contains("Max-Age=600"));
        assertNull(validation.get());
        verifyNoInteractions(accounts, sessions);
    }

    @Test void rejectsUnsolicitedTicketAndDisabledCallbackBeforeContactingCas() throws Exception {
        var response = new MockHttpServletResponse();
        controller.callback("ST-1", null, response);
        assertTrue(response.getRedirectedUrl().startsWith("/#cas_login_error="));
        assertNull(response.getHeader("Set-Cookie"));
        when(settings.requireCas()).thenThrow(BizException.forbidden("cas_login_disabled", "disabled"));
        for (String ticket : new String[]{null, "ST-1"}) {
            response = new MockHttpServletResponse();
            controller.callback(ticket, "1", response);
            assertEquals("/#cas_login_error=disabled", response.getRedirectedUrl());
            assertNull(response.getHeader("Set-Cookie"));
        }
        assertNull(validation.get());
        verifyNoInteractions(accounts, sessions);
    }

    @Test void failedValidationDoesNotRestartLogin() throws Exception {
        var response = new MockHttpServletResponse();
        controller.callback("ST-expired", "1", response);
        assertNotNull(validation.get());
        assertTrue(response.getRedirectedUrl().startsWith("/#cas_login_error="));
        assertTrue(response.getHeader("Set-Cookie").contains("Max-Age=0"));
        verifyNoInteractions(accounts, sessions);
    }

    @Test void rejectsMissingDisabledAdminOrInexactAccounts() {
        when(accounts.findByUsername("alice")).thenReturn(null, account("alice", "USER", 0),
                account("alice", "ADMIN", 1), account("Alice", "USER", 1));
        for (int i = 0; i < 4; i++) {
            var error = assertThrows(BizException.class, () -> cas.authenticate(config, "ST-1"));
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
