package com.ainexus.gateway.controller;
import com.ainexus.gateway.config.StaticStorageProperties;
import com.ainexus.gateway.service.AnnualReportDynamicConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test; import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.assertThat;
class PublicAnnualReportControllerTest {
 @TempDir Path temp;
 @Test void defaultIsDisabled() { var p=new StaticStorageProperties(); p.setRootDir(temp.toString()); var v=new PublicAnnualReportController(new AnnualReportDynamicConfigService(p,new ObjectMapper())).annualReport(); assertThat(v.enabled()).isFalse(); assertThat(v.videoUrl()).isEmpty(); }
 @Test void dynamicBindingTakesEffect() throws Exception { var p=new StaticStorageProperties(); p.setRootDir(temp.toString()); var s=new AnnualReportDynamicConfigService(p,new ObjectMapper()); s.save(new AnnualReportDynamicConfigService.View(true,"/static/movie.mp4","/static/poster.jpg","title","subtitle")); var v=new PublicAnnualReportController(s).annualReport(); assertThat(v.enabled()).isTrue(); assertThat(v.videoUrl()).isEqualTo("/static/movie.mp4"); }
 @Test void invalidSchemeIsRejected() throws Exception { var p=new StaticStorageProperties(); p.setRootDir(temp.toString()); var s=new AnnualReportDynamicConfigService(p,new ObjectMapper()); s.save(new AnnualReportDynamicConfigService.View(true,"javascript:alert(1)","data:text/html,x","t","s")); var v=new PublicAnnualReportController(s).annualReport(); assertThat(v.enabled()).isFalse(); assertThat(v.videoUrl()).isEmpty(); }
}
