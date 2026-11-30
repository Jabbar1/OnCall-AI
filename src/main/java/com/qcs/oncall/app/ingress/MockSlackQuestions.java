package com.qcs.oncall.app.ingress;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.app.investigation.InvestigationAssistance;
import com.qcs.oncall.connectors.mock.MockSlackThreadType;
import com.qcs.oncall.core.investigation.InvestigationSupervisor;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

@Service
final class MockSlackQuestions {
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final ApplicationRepository applications;
    private final InvestigationAssistance assistance;
    private final PolicyGate gate;
    private final DispatchAdmission admission;
    private final ObjectMapper json;

    record Route(long application, String client, String actor, String aiBinding, String replyBinding) {}
    record Question(String workspace, String channel, String sender, String mention,
                    String thread, long investigation, String digest) {}

    MockSlackQuestions(JdbcTemplate jdbc, TransactionOperations transactions, ApplicationRepository applications,
                       InvestigationAssistance assistance, PolicyGate gate, DispatchAdmission admission, ObjectMapper json) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.applications = applications;
        this.assistance = assistance;
        this.gate = gate;
        this.admission = admission;
        this.json = json;
    }

    String answer(Question question) {
        var route = route(question);
        if (route == null) return "IGNORED";
        var app = applications.findById(route.application()).orElse(null);
        if (app == null) return "IGNORED";
        var reply = new ExecutionRequest(app.serviceKey(),app.environmentKey(),route.replyBinding(),
                MockSlackThreadType.OPERATION,route.actor(),route.client());
        if (!replyAllowed(reply, question)) return "IGNORED";
        String key = "mock-slack-qa:" + question.digest();
        if (!jdbc.queryForList("SELECT id FROM outbox WHERE idempotency_key=?", key).isEmpty()) return "DUPLICATE";

        try {
            var outcome = assistance.assist(app,route.client(),question.investigation(),route.actor(),route.aiBinding(),null);
            if (outcome.isEmpty()) return "IGNORED";
            var review = new ExecutionRequest(app.serviceKey(),app.environmentKey(),route.aiBinding(),
                    com.qcs.oncall.connectors.mock.MockIntelligenceType.OPERATION,route.actor(),route.client());
            return admission.run(() -> {
                if (!route.equals(route(question)) || !replyAllowed(reply, question) || !gate.authorize(review).allowed()) {
                    return "IGNORED";
                }
                var payload = encode(Map.of("eventId", question.investigation(), "workspaceId", question.workspace(),
                        "channelId", question.channel(), "threadTs", question.thread(),
                        "summary", outcome.get().result().summary(), "completion", outcome.get().completion().name()));
                try {
                    transactions.execute(status -> {
                        var now = LocalDateTime.now(ZoneOffset.UTC);
                        jdbc.update("""
                                INSERT INTO outbox(idempotency_key,type,sanitized_payload_json,state,next_attempt_at,created_at)
                                VALUES (?,'MOCK_SLACK_QA_REPLY',?,'SENT',?,?)
                                """,key,payload,now,now);
                        return null;
                    });
                    return "ACCEPTED";
                } catch (DuplicateKeyException duplicate) {
                    return "DUPLICATE";
                }
            });
        } catch (InvestigationSupervisor.Denied denied) {
            return "IGNORED";
        }
    }

    private Route route(Question question) {
        return jdbc.query("""
                SELECT application_id,client_scope,actor_id,ai_binding,reply_binding FROM slack_question_routes
                WHERE workspace_id=? AND channel_id=? AND sender_user_id=? AND mention_user_id=? AND enabled=true
                """,(rs,row) -> new Route(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5)),
                question.workspace(),question.channel(),question.sender(),question.mention()).stream().findFirst().orElse(null);
    }

    private boolean replyAllowed(ExecutionRequest request, Question question) {
        var decision = gate.authorize(request);
        if (!decision.allowed()) return false;
        var target = decision.snapshot();
        return "mock-slack-thread".equals(target.typeKey()) && target.schemaVersion() == 1
                && "mock://slack-thread".equals(target.endpointRef())
                && Map.of("threadScope",question.workspace() + ":" + question.channel()).equals(target.mapping());
    }

    private String encode(Map<String, Object> payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Cannot encode synthetic answer");
        }
    }
}
