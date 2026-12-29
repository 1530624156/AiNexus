package com.ainexus.gateway.controller;

import com.ainexus.gateway.config.AnnualReportProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public, anonymous annual report media configuration. */
@RestController
@RequestMapping("/api/public")
@RequiredArgsConstructor
public class PublicAnnualReportController {
    private final AnnualReportProperties properties;

    @GetMapping("/annual-report")
    public AnnualReportView annualReport() {
        String videoUrl = safeUrl(properties.getVideoUrl());
        String posterUrl = safeUrl(properties.getPosterUrl());
        boolean enabled = properties.isEnabled() && !videoUrl.isEmpty();
        return new AnnualReportView(enabled, videoUrl, safeText(properties.getTitle()),
                safeText(properties.getSubtitle()), posterUrl);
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
