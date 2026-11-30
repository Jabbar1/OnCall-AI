package com.qcs.oncall.app.config;

import com.qcs.oncall.app.security.MockOperationAuthorization;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "oncall.mock-grants.actor")
@EnableConfigurationProperties(MockGrantConfiguration.Grants.class)
class MockGrantConfiguration {
    @ConfigurationProperties("oncall.mock-grants")
    record Grants(String actor, List<MockOperationAuthorization.Grant> operations) {}

    @Bean
    InitializingBean configureMockGrants(MockOperationAuthorization authorization, Grants grants) {
        return () -> authorization.replaceGrants(grants.actor(),
                grants.operations() == null ? Set.of() : Set.copyOf(grants.operations()));
    }
}
