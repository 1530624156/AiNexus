package com.ainexus.gateway.service;

import com.ainexus.gateway.config.StaticStorageProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AnnualReportDynamicConfigService {
    private static final String META = ".ainexus-annual-report.json";
    private final StaticStorageProperties storage;
    private final ObjectMapper mapper;
    public record View(boolean enabled, String videoUrl, String posterUrl, String title, String subtitle) {}
    private static final String DEFAULT_TITLE = "AiNexus 2026 年度全站报告";
    private static final String DEFAULT_SUBTITLE = "回顾 2026 这一年，全景呈现 AiNexus 全站高光数据、产品演进与社区成长。";

    public View view() {
        View fallback = new View(false, "", "", DEFAULT_TITLE, DEFAULT_SUBTITLE);
        Path file = Path.of(storage.getRootDir()).resolve(META).normalize();
        if (!Files.isRegularFile(file) || !file.startsWith(Path.of(storage.getRootDir()).toAbsolutePath().normalize())) return fallback;
        try {
            Map<?, ?> value = mapper.readValue(Files.readString(file, StandardCharsets.UTF_8), Map.class);
            return new View(
                    bool(value.get("enabled"), fallback.enabled()), text(value.get("videoUrl"), fallback.videoUrl()),
                    text(value.get("posterUrl"), fallback.posterUrl()), text(value.get("title"), fallback.title()),
                    text(value.get("subtitle"), fallback.subtitle()));
        } catch (Exception ignored) { return fallback; }
    }

    public View save(View value) throws IOException {
        Path root = Path.of(storage.getRootDir()).toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path temp = Files.createTempFile(root, ".ainexus-annual-report-", ".tmp");
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), value);
            Files.move(temp, root.resolve(META), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
        return value;
    }

    public void clearReference(String filename) throws IOException {
        View current = view();
        boolean changed = filename.equals(fileName(current.videoUrl())) || filename.equals(fileName(current.posterUrl()));
        if (changed) save(new View(current.enabled(), filename.equals(fileName(current.videoUrl())) ? "" : current.videoUrl(), filename.equals(fileName(current.posterUrl())) ? "" : current.posterUrl(), current.title(), current.subtitle()));
    }

    private static String fileName(String url) { return url != null && url.startsWith("/static/") ? url.substring(8) : ""; }
    private static boolean bool(Object v, boolean fallback) { return v instanceof Boolean b ? b : fallback; }
    private static String text(Object v, String fallback) { return v instanceof String s ? s : fallback; }
}
