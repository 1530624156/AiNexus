package com.ainexus.gateway.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Public annual report media configuration. */
@Data
@ConfigurationProperties(prefix = "ainexus.annual-report")
public class AnnualReportProperties {
    private boolean enabled = true;
    private String videoUrl = "";
    private String title = "AiNexus 2026 年度全站报告";
    private String subtitle = "回顾 2026 这一年，全景呈现 AiNexus 全站高光数据、产品演进与社区成长。";
    private String posterUrl = "";
}
