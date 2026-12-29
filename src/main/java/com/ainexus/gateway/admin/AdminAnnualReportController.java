package com.ainexus.gateway.admin;

import com.ainexus.gateway.service.AnnualReportDynamicConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

@RestController
@RequestMapping("/api/admin/annual-report")
@RequiredArgsConstructor
public class AdminAnnualReportController {
    private final AnnualReportDynamicConfigService annual;

    @GetMapping
    public AnnualReportDynamicConfigService.View get() { return annual.view(); }

    @PutMapping
    public AnnualReportDynamicConfigService.View save(@RequestBody AnnualReportDynamicConfigService.View request) throws IOException {
        if (request == null) throw bad("请求不能为空");
        return annual.save(new AnnualReportDynamicConfigService.View(request.enabled(), safeUrl(request.videoUrl()), safeUrl(request.posterUrl()), safeText(request.title()), safeText(request.subtitle())));
    }
    private static String safeUrl(String value) { String s = value == null ? "" : value.trim(); if (s.isEmpty() || s.startsWith("/static/") || s.startsWith("http://") || s.startsWith("https://")) return s; throw bad("URL 仅支持 /static/... 或 http/https"); }
    private static String safeText(String s) { return s == null ? "" : s; }
    private static ResponseStatusException bad(String msg) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg); }
}
