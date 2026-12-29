package com.ainexus.gateway.config;

import com.ainexus.gateway.auth.AdminAuthInterceptor;
import com.ainexus.gateway.auth.AdminSessionInterceptor;
import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.InternalAuthInterceptor;
import com.ainexus.gateway.controller.PublicAnnualReportController;
import com.ainexus.gateway.service.AnnualReportDynamicConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.mock;

@SpringJUnitConfig(PublicAnnualReportWebMvcTest.TestConfig.class)
@WebAppConfiguration
class PublicAnnualReportWebMvcTest {
    @Configuration
    @EnableWebMvc
    static class TestConfig {
        @Bean GatewayProperties gatewayProperties() { return new GatewayProperties(); }
        @Bean StaticStorageProperties staticStorageProperties() { return new StaticStorageProperties(); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean AnnualReportDynamicConfigService annualReportDynamicConfigService(StaticStorageProperties p, ObjectMapper m) { return new AnnualReportDynamicConfigService(p, m); }
        @Bean InternalAuthInterceptor internalAuthInterceptor() { return mock(InternalAuthInterceptor.class); }
        @Bean AdminAuthInterceptor adminAuthInterceptor() { return mock(AdminAuthInterceptor.class); }
        @Bean ConsoleAuthInterceptor consoleAuthInterceptor() { return mock(ConsoleAuthInterceptor.class); }
        @Bean AdminSessionInterceptor adminSessionInterceptor() { return mock(AdminSessionInterceptor.class); }
        @Bean WebConfig webConfig(InternalAuthInterceptor internal, AdminAuthInterceptor admin,
                                  ConsoleAuthInterceptor console, AdminSessionInterceptor session,
                                  GatewayProperties properties) {
            return new WebConfig(internal, admin, console, session, properties);
        }
        @Bean PublicAnnualReportController publicAnnualReportController(AnnualReportDynamicConfigService dynamic) {
            return new PublicAnnualReportController(dynamic);
        }
    }

    @Autowired WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void configure() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void anonymousPublicAnnualReportRequestIsNotIntercepted() throws Exception {
        mockMvc.perform(get("/api/public/annual-report"))
                .andExpect(status().isOk());
    }
}
