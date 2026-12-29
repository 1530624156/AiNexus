package com.ainexus.gateway.controller;

import com.ainexus.gateway.annual.AnnualReport;
import com.ainexus.gateway.annual.AnnualReportService;
import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService.SessionAccount;
import com.ainexus.gateway.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AnnualReportController {
    private final AnnualReportService service;

    @GetMapping("/api/console/annual-report/2026")
    public AnnualReport report(HttpServletRequest request) {
        if (!(request.getAttribute(ConsoleAuthInterceptor.ATTRIBUTE) instanceof SessionAccount session)
                || session.id() == null) {
            throw BizException.unauthorized("console_login_required", "Console login is required");
        }
        return service.report(session.id());
    }
}
