package com.ainexus.gateway.config;

import com.ainexus.gateway.auth.AdminAuthInterceptor;
import com.ainexus.gateway.auth.AdminSessionInterceptor;
import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.InternalAuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistration;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.file.Path;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Web 层配置: 内部鉴权拦截器(/v1/**) + CORS。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final InternalAuthInterceptor internalAuthInterceptor;
    private final AdminAuthInterceptor adminAuthInterceptor;
    private final ConsoleAuthInterceptor consoleAuthInterceptor;
    private final AdminSessionInterceptor adminSessionInterceptor;
    private final GatewayProperties gatewayProperties;
    private final StaticStorageProperties staticStorageProperties;

    public WebConfig(InternalAuthInterceptor internalAuthInterceptor, AdminAuthInterceptor adminAuthInterceptor,
                     ConsoleAuthInterceptor consoleAuthInterceptor, AdminSessionInterceptor adminSessionInterceptor,
                     GatewayProperties gatewayProperties) {
        this(internalAuthInterceptor, adminAuthInterceptor, consoleAuthInterceptor, adminSessionInterceptor, gatewayProperties, new StaticStorageProperties());
    }
    @org.springframework.beans.factory.annotation.Autowired
    public WebConfig(InternalAuthInterceptor internalAuthInterceptor, AdminAuthInterceptor adminAuthInterceptor,
                     ConsoleAuthInterceptor consoleAuthInterceptor, AdminSessionInterceptor adminSessionInterceptor,
                     GatewayProperties gatewayProperties, StaticStorageProperties staticStorageProperties) {
        this.internalAuthInterceptor = internalAuthInterceptor; this.adminAuthInterceptor = adminAuthInterceptor;
        this.consoleAuthInterceptor = consoleAuthInterceptor; this.adminSessionInterceptor = adminSessionInterceptor;
        this.gatewayProperties = gatewayProperties; this.staticStorageProperties = staticStorageProperties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String path;
                try { path = URLDecoder.decode(request.getRequestURI(), StandardCharsets.UTF_8); } catch (Exception e) { response.setStatus(404); return false; }
                if (path.contains("..") || path.matches(".*(?:/|^)\\.[^/]*.*")) { response.setStatus(404); return false; }
                response.setHeader("X-Content-Type-Options", "nosniff");
                return true;
            }
        }).addPathPatterns("/static/**");
        registry.addInterceptor(internalAuthInterceptor)
                .addPathPatterns("/v1/**");
        registry.addInterceptor(consoleAuthInterceptor)
                .addPathPatterns("/api/console/**", "/api/auth/me", "/api/admin/forms", "/api/admin/forms/**")
                .excludePathPatterns("/api/console/github/callback", "/api/console/github/login-authorize",
                        "/api/public/**");
        registry.addInterceptor(adminAuthInterceptor)
                .addPathPatterns("/api/admin/**")
                .excludePathPatterns("/api/admin/forms", "/api/admin/forms/**", "/api/public/**");
        registry.addInterceptor(adminSessionInterceptor)
                .addPathPatterns("/api/admin/forms", "/api/admin/forms/**")
                .excludePathPatterns("/api/public/**");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String root = Path.of(staticStorageProperties.getRootDir()).toAbsolutePath().normalize().toUri().toString();
        registry.addResourceHandler(staticStorageProperties.getPublicPrefix() + "/**")
                .addResourceLocations(root.endsWith("/") ? root : root + "/")
                .setCachePeriod(2592000);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String origins = gatewayProperties.getCors().getAllowedOrigins();
        String[] allowedOrigins = (origins == null || origins.isBlank())
                ? new String[]{"*"}
                : origins.split(",");
        registry.addMapping("/v1/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("*");
        registry.addMapping("/api/admin/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*");
        registry.addMapping("/api/auth/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("*");
        registry.addMapping("/api/console/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*");
        registry.addMapping("/api/payments/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("POST", "OPTIONS")
                .allowedHeaders("*");
        registry.addMapping("/api/public/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "OPTIONS")
                .allowedHeaders("*");
    }
}
