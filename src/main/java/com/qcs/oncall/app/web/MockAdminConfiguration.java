package com.qcs.oncall.app.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
class MockAdminConfiguration {
    @Bean
    MockAdminIdentity mockAdminIdentity(
            @Value("${oncall.mock-admin.token}") String token,
            @Value("${oncall.mock-admin.actor}") String actor,
            @Value("${oncall.mock-admin.environment}") String environment) {
        return new MockAdminIdentity(token, actor, environment);
    }

    @Bean
    FilterRegistrationBean<MockAdminAccess> mockAdminAccess(MockAdminIdentity identity) {
        var registration = new FilterRegistrationBean<>(new MockAdminAccess(identity));
        registration.addUrlPatterns("/api/v1/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
