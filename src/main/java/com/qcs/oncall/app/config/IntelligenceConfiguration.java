package com.qcs.oncall.app.config;

import com.qcs.oncall.ai.mock.MockIntelligenceProvider;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider;
import com.qcs.oncall.connectors.mock.MockIntelligenceType;
import com.qcs.oncall.core.investigation.InvestigationSupervisor;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class IntelligenceConfiguration {
    @Bean
    IntelligenceProvider intelligenceProvider() {
        return new MockIntelligenceProvider();
    }

    @Bean
    MockIntelligenceType mockIntelligenceType() {
        return new MockIntelligenceType();
    }

    @Bean(destroyMethod = "close")
    InvestigationSupervisor investigationSupervisor(IntelligenceProvider provider, ScopedLogSearch logs) {
        return new InvestigationSupervisor(provider, logs);
    }
}
