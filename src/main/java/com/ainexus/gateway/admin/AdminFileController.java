package com.ainexus.gateway.admin;

import com.ainexus.gateway.config.StaticStorageProperties;
import com.ainexus.gateway.service.AnnualReportDynamicConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/admin/files")
@RequiredArgsConstructor
public class AdminFileController {
    private static final Set<String> ALLOWED = Set.of("mp4", "webm", "mov", "m4v", "jpg", "jpeg", "png", "webp", "gif", "pdf");
    private final StaticStorageProperties storage;
    private final AnnualReportDynamicConfigService annual;

    @GetMapping
    public Map<String, Object> list() throws IOException {
        Path root = root(); List<FileView> files = new ArrayList<>();
        try (var stream = Files.list(root)) { stream.filter(Files::isRegularFile).filter(p -> !p.getFileName().toString().startsWith(".")).forEach(p -> { try { files.add(view(p)); } catch (IOException ignored) {} }); }
        files.sort(Comparator.comparing(FileView::updatedAt).reversed());
        return Map.of("rootDir", root.toString(), "publicPrefix", storage.getPublicPrefix(), "files", files);
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FileView upload(@RequestPart("file") MultipartFile file, @RequestParam(defaultValue = "false") boolean overwrite) throws IOException {
        if (file == null || file.isEmpty()) throw bad("上传文件不能为空");
        String name = clean(file.getOriginalFilename()); String ext = extension(name);
        if (!ALLOWED.contains(ext)) throw bad("不允许的文件后缀，仅支持 mp4、webm、mov、m4v、jpg、jpeg、png、webp、gif、pdf");
        Path root = root(); Path target = root.resolve(name).normalize();
        if (!target.getParent().equals(root)) throw bad("非法文件名");
        if (Files.exists(target) && !overwrite) throw bad("文件已存在，请勾选覆盖或更换文件名");
        Path temp = Files.createTempFile(root, ".upload-", ".tmp");
        try (InputStream input = file.getInputStream()) { Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING); Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        finally { Files.deleteIfExists(temp); }
        return view(target);
    }

    @DeleteMapping("/{filename:.+}")
    public Map<String, Object> delete(@PathVariable String filename) throws IOException {
        String name = clean(filename); Path target = root().resolve(name).normalize(); if (!target.getParent().equals(root())) throw bad("非法文件名");
        if (!Files.deleteIfExists(target)) throw bad("文件不存在"); annual.clearReference(name); return Map.of("deleted", name);
    }

    private Path root() throws IOException { Path root = Path.of(storage.getRootDir()).toAbsolutePath().normalize(); try { Files.createDirectories(root); } catch (Exception e) { throw new IOException("无法创建静态目录，请检查权限: " + root, e); } return root; }
    private FileView view(Path p) throws IOException { String name = p.getFileName().toString(); return new FileView(name, storage.getPublicPrefix() + "/" + name, Files.size(p), Files.probeContentType(p), Files.getLastModifiedTime(p).toInstant(), name.equals(fileName(annual.view().videoUrl())), name.equals(fileName(annual.view().posterUrl()))); }
    private static String clean(String raw) { if (raw == null) throw bad("文件名不能为空"); String name = raw.replace('\u0000', ' ').trim(); if (name.contains("/") || name.contains("\\") || name.contains("..") || name.startsWith(".") || name.isBlank()) throw bad("非法文件名"); return name; }
    private static String extension(String name) { int i = name.lastIndexOf('.'); return i > 0 ? name.substring(i + 1).toLowerCase(Locale.ROOT) : ""; }
    private static String fileName(String url) { return url != null && url.startsWith("/static/") ? url.substring(8) : ""; }
    private static ResponseStatusException bad(String msg) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg); }
    public record FileView(String filename, String url, long size, String contentType, Instant updatedAt, boolean isAnnualVideo, boolean isAnnualPoster) {}
}
