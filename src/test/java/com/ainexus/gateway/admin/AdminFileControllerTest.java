package com.ainexus.gateway.admin;

import com.ainexus.gateway.config.StaticStorageProperties;
import com.ainexus.gateway.service.AnnualReportDynamicConfigService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AdminFileControllerTest {
    @TempDir Path temp;

    private AdminFileController controller(AnnualReportDynamicConfigService annual) {
        StaticStorageProperties properties = new StaticStorageProperties(); properties.setRootDir(temp.toString());
        return new AdminFileController(properties, annual);
    }

    @Test void uploadListAndRejectDangerousExtensions() throws Exception {
        var annual = mock(AnnualReportDynamicConfigService.class);
        when(annual.view()).thenReturn(new com.ainexus.gateway.service.AnnualReportDynamicConfigService.View(false, "", "", "", ""));
        var c = controller(annual);
        var result = c.upload(new MockMultipartFile("file", "movie.MP4", "video/mp4", new byte[]{1, 2, 3}), false);
        assertThat(result.filename()).isEqualTo("movie.MP4"); assertThat(Files.size(temp.resolve("movie.MP4"))).isEqualTo(3);
        assertThat(c.list().get("files")).asList().hasSize(1);
        assertThatThrownBy(() -> c.upload(new MockMultipartFile("file", "evil.html", "text/html", new byte[1]), false))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("不允许");
        assertThatThrownBy(() -> c.upload(new MockMultipartFile("file", "x.js", "text/javascript", new byte[1]), false)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> c.upload(new MockMultipartFile("file", "x.svg", "image/svg+xml", new byte[1]), false)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void rejectsTraversalAndClearsReferencedFile() throws Exception {
        var annual = mock(AnnualReportDynamicConfigService.class);
        when(annual.view()).thenReturn(new com.ainexus.gateway.service.AnnualReportDynamicConfigService.View(true, "/static/movie.mp4", "", "", ""));
        var c = controller(annual);
        assertThatThrownBy(() -> c.upload(new MockMultipartFile("file", "../movie.mp4", "video/mp4", new byte[1]), false)).isInstanceOf(ResponseStatusException.class);
        Files.write(temp.resolve("movie.mp4"), new byte[]{1}); c.delete("movie.mp4"); verify(annual).clearReference("movie.mp4");
        assertThat(Files.exists(temp.resolve("movie.mp4"))).isFalse();
    }
}
