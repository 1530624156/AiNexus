package com.ainexus.gateway.controller;

import com.ainexus.gateway.service.AnnualReportDynamicConfigService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public, anonymous annual report media configuration. */
@RestController
@RequestMapping("/api/public")
public class PublicAnnualReportController {
    private final AnnualReportDynamicConfigService dynamic;
    public PublicAnnualReportController(AnnualReportDynamicConfigService dynamic) { this.dynamic = dynamic; }

    @GetMapping("/annual-report")
    public AnnualReportView annualReport() {
        AnnualReportDynamicConfigService.View configured = dynamic.view();
        String videoUrl = safeUrl(configured.videoUrl());
        String posterUrl = safeUrl(configured.posterUrl());
        boolean enabled = configured.enabled() && !videoUrl.isEmpty();
        return new AnnualReportView(enabled, videoUrl, safeText(configured.title()), safeText(configured.subtitle()), posterUrl);
    }

    static String safeUrl(String value) {
        if (value == null) return "";
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("/")
                || trimmed.regionMatches(true, 0, "http://", 0, 7)
                || trimmed.regionMatches(true, 0, "https://", 0, 8)) return trimmed;
        return "";
    }

    private static String safeText(String value) { return value == null ? "" : value; }

    public record AnnualReportView(boolean enabled, String videoUrl, String title, String subtitle, String posterUrl) {}
}
