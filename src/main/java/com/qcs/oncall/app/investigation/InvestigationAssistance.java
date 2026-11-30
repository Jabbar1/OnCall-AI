package com.qcs.oncall.app.investigation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider.Budget;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider.InvestigationContext;
import com.qcs.oncall.api.contract.event.OperationalEvent;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Search;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.api.contract.repository.ApplicationRepository.Application;
import com.qcs.oncall.connectors.mock.MockIntelligenceType;
import com.qcs.oncall.core.investigation.InvestigationEvidence;
import com.qcs.oncall.core.investigation.InvestigationSupervisor;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public final class InvestigationAssistance {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final PolicyGate gate;
    private final InvestigationSupervisor supervisor;

    record Stored(String event, String evidence) {}

    public InvestigationAssistance(JdbcTemplate jdbc, ObjectMapper json, PolicyGate gate,
                                    InvestigationSupervisor supervisor) {
        this.jdbc = jdbc;
        this.json = json;
        this.gate = gate;
        this.supervisor = supervisor;
    }

    public Optional<InvestigationSupervisor.Outcome> assist(Application app, String client, long eventId,
            String actor, String aiBinding, String logBinding) {
        var request = new ExecutionRequest(app.serviceKey(), app.environmentKey(), aiBinding,
                MockIntelligenceType.OPERATION, actor, client);
        if (!allows(request)) throw new InvestigationSupervisor.Denied();
        return jdbc.query("""
                SELECT e.sanitized_payload_json,i.evidence_json FROM dlq_investigations i
                JOIN operational_events e ON e.id=i.event_id WHERE e.id=? AND e.app_id=? AND i.client_scope=?
                """, (rs, row) -> new Stored(rs.getString(1),rs.getString(2)), eventId, app.id(), client)
                .stream().findFirst().map(stored -> investigate(stored, request, eventId, logBinding));
    }

    private InvestigationSupervisor.Outcome investigate(Stored stored, ExecutionRequest request, long eventId,
                                                        String logBinding) {
        try {
            var event = json.readValue(stored.event(), OperationalEvent.class);
            var findings = json.readerForListOf(ScopedLogSearch.Finding.class)
                    .<List<ScopedLogSearch.Finding>>readValue(stored.evidence());
            var context = new InvestigationContext(1, "dlq-" + eventId, request.service(), request.environment(),
                    request.clientScope(), event, InvestigationEvidence.from(findings),
                    logBinding == null ? List.of() : List.of(Template.DLQ_ERRORS.operation()),
                    new Budget(logBinding == null ? 0 : 1, 2));
            Search tool = logBinding == null ? null : new Search(new ExecutionRequest(request.service(),
                    request.environment(), logBinding, Template.DLQ_ERRORS.operation(), request.actor(), request.clientScope()),
                    Template.DLQ_ERRORS, event.occurredAt().minusSeconds(299), event.occurredAt().plusSeconds(1), 20);
            return supervisor.investigate(context, tool, () -> allows(request));
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored investigation data");
        }
    }

    private boolean allows(ExecutionRequest request) {
        var result = gate.authorize(request);
        if (!result.allowed()) return false;
        var configured = result.snapshot();
        return "mock-intelligence".equals(configured.typeKey()) && configured.schemaVersion() == 1
                && "mock://intelligence".equals(configured.endpointRef())
                && java.util.Map.of("purpose", "dlq-review").equals(configured.mapping());
    }
}
