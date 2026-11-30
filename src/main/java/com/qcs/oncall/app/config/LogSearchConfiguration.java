package com.qcs.oncall.app.config;

import com.qcs.oncall.api.contract.log.LogSearchProvider;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.connectors.mock.MockSplunkSearch;
import com.qcs.oncall.connectors.mock.MockSplunkMonitorType;
import com.qcs.oncall.connectors.mock.MockSplunkType;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class LogSearchConfiguration {
    @Bean
    MockSplunkType mockSplunkType() {
        return new MockSplunkType();
    }

    @Bean
    LogSearchProvider mockSplunkSearch(MockSplunkType type) {
        return new MockSplunkSearch(type);
    }

    @Bean
    MockSplunkMonitorType mockSplunkMonitorType() {
        return new MockSplunkMonitorType();
    }

    @Bean
    LogSearchProvider mockSplunkMonitorSearch(MockSplunkMonitorType type) {
        return new MockSplunkSearch(type);
    }

    @Bean
    ScopedLogSearch scopedLogSearch(PolicyGate gate, DispatchAdmission admission, List<LogSearchProvider> providers) {
        return new ScopedLogSearch(gate, admission, providers);
    }
}
