package com.qcs.oncall.app.config;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.app.persistence.JdbcConnectorRepository;
import com.qcs.oncall.connectors.mock.MockGrafanaType;
import com.qcs.oncall.core.registry.ConnectorRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

@Configuration(proxyBeanMethods=false)
public class ConnectorConfiguration {
    @Bean org.springframework.boot.ApplicationRunner verifyConnectorCatalog(ConnectorRegistry registry) {
        return args -> registry.verifyPersistedTypes();
    }
    @Bean ConnectorType mockGrafanaType() { return new MockGrafanaType(); }
    @Bean ConnectorType mockSlackThreadType() { return new com.qcs.oncall.connectors.mock.MockSlackThreadType(); }
    @Bean ConnectorRepository connectorRepository(JdbcTemplate jdbc,TransactionOperations mutations,ObjectMapper json) {
        return new JdbcConnectorRepository(jdbc,mutations,json,Clock.systemUTC());
    }
    @Bean ConnectorRegistry connectorRegistry(List<ConnectorType> types,ConnectorRepository repository,ApplicationRepository applications) {
        return new ConnectorRegistry(types,repository,applications);
    }
}
