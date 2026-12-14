package com.ainexus.gateway.service;

import com.ainexus.gateway.admin.ConsoleAccountService;
import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.entity.Account;
import lombok.RequiredArgsConstructor;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.springframework.stereotype.Service;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class CasLoginService {
    private static final String CAS_NS = "http://www.yale.edu/tp/cas";
    private static final int MAX_RESPONSE = 64 * 1024;
    private final ConsoleAccountService accounts;
    private final OkHttpClient http = new OkHttpClient.Builder()
            .callTimeout(10, TimeUnit.SECONDS).followRedirects(false).retryOnConnectionFailure(false).build();

    public String loginUrl(LoginSettingsService.Settings settings, String state) {
        return endpoint(settings, "/login", state).build().toString();
    }

    public Account authenticate(LoginSettingsService.Settings settings, String state, String ticket) {
        if (ticket == null || ticket.isBlank() || ticket.length() > 4096) throw invalidTicket();
        HttpUrl url = endpoint(settings, "/serviceValidate", state).addQueryParameter("ticket", ticket).build();
        Request request = new Request.Builder().url(url).header("Accept", "application/xml, text/xml").build();
        String username;
        try (var response = http.newCall(request).execute()) {
            if (response.code() != 200 || response.body() == null) throw invalidTicket();
            byte[] xml = response.body().byteStream().readNBytes(MAX_RESPONSE + 1);
            if (xml.length > MAX_RESPONSE) throw invalidTicket();
            username = parseUser(xml);
        } catch (IOException e) {
            throw BizException.badRequest("cas_unavailable", "无法连接统一认证服务，请稍后重试");
        }
        Account account = accounts.findByUsername(username);
        // MySQL may compare usernames case/accent-insensitively. Only trust an exact local match.
        if (account == null || !username.equals(account.getUsername()) || !"USER".equals(account.getRole())
                || !Integer.valueOf(1).equals(account.getStatus())) {
            throw BizException.forbidden("cas_account_unavailable", "未找到同名的可用普通账号，请联系管理员");
        }
        return account;
    }

    private HttpUrl.Builder endpoint(LoginSettingsService.Settings settings, String path, String state) {
        String service = settings.publicBaseUrl() + "/api/auth/cas/callback?state=" + state;
        return HttpUrl.get(settings.casServerUrl() + path).newBuilder().addQueryParameter("service", service);
    }

    static String parseUser(byte[] xml) {
        try {
            var factory = DocumentBuilderFactory.newNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            Element root = builder.parse(new ByteArrayInputStream(xml)).getDocumentElement();
            if (!CAS_NS.equals(root.getNamespaceURI()) || !"serviceResponse".equals(root.getLocalName())
                    || root.getElementsByTagNameNS(CAS_NS, "authenticationFailure").getLength() != 0) {
                throw invalidTicket();
            }
            Element success = onlyChild(root, "authenticationSuccess");
            Element user = onlyChild(success, "user");
            if (user.getElementsByTagName("*").getLength() != 0) throw invalidTicket();
            String name = user.getTextContent().trim();
            if (name.isBlank() || name.length() > 64) throw invalidTicket();
            return name;
        } catch (SAXException | IOException | ParserConfigurationException e) {
            throw invalidTicket();
        }
    }

    private static Element onlyChild(Element parent, String name) {
        var elements = parent.getElementsByTagNameNS(CAS_NS, name);
        Node node = elements.item(0);
        if (elements.getLength() != 1 || node.getParentNode() != parent) throw invalidTicket();
        return (Element) node;
    }

    private static BizException invalidTicket() {
        return BizException.unauthorized("invalid_cas_ticket", "统一认证票据无效或已过期，请重新登录");
    }
}
