package com.qcs.oncall.app.ingress;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.qcs.oncall.api.contract.event.EventInbox;
import com.qcs.oncall.api.contract.event.OperationalEvent;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.connectors.slack.SlackSignature;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "oncall.mock-slack.enabled", havingValue = "true")
public final class MockSlackIngress {
    public static final String PATH = "/api/v1/events/slack";
    private static final int MAX_BODY = 32_768;
    private static final Pattern ID = Pattern.compile("[A-Z][A-Z0-9]{1,31}");
    private static final Pattern MESSAGE_TIME = Pattern.compile("[0-9]{1,12}\\.[0-9]{6}");
    private static final Pattern ALERT = Pattern.compile("DLQ queue=([a-z][a-z0-9_-]{0,79}) count=([0-9]{1,9})");
    private static final Pattern QUESTION = Pattern.compile("<@(U[A-Z0-9]{1,31})> investigation=([1-9][0-9]{0,17})");
    private final SlackSignature signatures;
    private final MockSlackQuestions questions;
    private final String ownBotId;
    private final ObjectReader reader;
    private final JdbcTemplate jdbc;
    private final EventInbox inbox;
    private final DispatchAdmission admission;
    private final Clock clock = Clock.systemUTC();

    private record Route(String service, String environment, String client) {}

    MockSlackIngress(@Value("${oncall.mock-slack.signing-secret}") String signingSecret,
                     @Value("${oncall.mock-slack.own-bot-id}") String ownBotId,
                     ObjectMapper json, JdbcTemplate jdbc, EventInbox inbox, DispatchAdmission admission, MockSlackQuestions questions) {
        if (!ID.matcher(ownBotId).matches() || !ownBotId.startsWith("B")) {
            throw new IllegalArgumentException("Invalid Slack fixture bot ID");
        }
        signatures = new SlackSignature(signingSecret);
        this.ownBotId = ownBotId;
        reader = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
        this.jdbc = jdbc;
        this.inbox = inbox;
        this.admission = admission;
        this.questions = questions;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, String>> receive(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BODY) return reply(413, "PAYLOAD_TOO_LARGE");
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) return reply(413, "PAYLOAD_TOO_LARGE");
        var received = clock.instant();
        if (!signatures.verifies(request.getHeader("X-Slack-Request-Timestamp"),
                request.getHeader("X-Slack-Signature"), body, received)) return reply(401, "INVALID_SIGNATURE");

        JsonNode envelope;
        try {
            envelope = reader.readValue(body);
        } catch (IOException invalid) {
            return reply(400, "INVALID_EVENT");
        }
        if (envelope == null || !envelope.isObject()) return reply(400, "INVALID_EVENT");
        if ("url_verification".equals(text(envelope, "type"))) {
            String challenge = text(envelope, "challenge");
            return challenge.matches("[A-Za-z0-9_-]{1,256}")
                    ? ResponseEntity.ok(Map.of("challenge", challenge)) : reply(400, "INVALID_EVENT");
        }
        if (!"event_callback".equals(text(envelope, "type"))) return reply(200, "IGNORED");
        try {
            if ("app_mention".equals(text(envelope.path("event"),"type"))) return question(envelope);
            return admission.run(() -> accept(envelope, received));
        } catch (DataAccessException | org.springframework.transaction.TransactionException | IllegalStateException unavailable) {
            return reply(503, "UNAVAILABLE");
        } catch (IllegalArgumentException invalid) {
            return reply(400, "INVALID_EVENT");
        }
    }

    private ResponseEntity<Map<String,String>> question(JsonNode envelope) {
        var event = envelope.path("event");
        String workspace = text(envelope,"team_id");
        String channel = text(event,"channel");
        String user = text(event,"user");
        String message = text(event,"ts");
        String thread = event.has("thread_ts") ? text(event,"thread_ts") : message;
        var command = QUESTION.matcher(text(event,"text"));
        if (!validId(workspace,"T") || !ID.matcher(channel).matches() || !validId(user,"U")
                || event.has("bot_id") || !MESSAGE_TIME.matcher(message).matches()
                || !MESSAGE_TIME.matcher(thread).matches() || !command.matches()) return reply(200,"IGNORED");
        return reply(200,questions.answer(new MockSlackQuestions.Question(workspace,channel,user,command.group(1),
                thread,Long.parseLong(command.group(2)),digest(workspace + ":" + channel + ":" + message))));
    }

    private ResponseEntity<Map<String, String>> accept(JsonNode envelope, Instant received) {
        var event = envelope.path("event");
        String workspace = text(envelope, "team_id");
        String channel = text(event, "channel");
        String bot = text(event, "bot_id");
        String messageTime = text(event, "ts");
        String subtype = text(event, "subtype");
        var alert = ALERT.matcher(text(event, "text"));
        if (!"message".equals(text(event, "type")) || !(subtype.isEmpty() || subtype.equals("bot_message"))
                || !validId(workspace, "T") || !ID.matcher(channel).matches()
                || !validId(bot, "B") || ownBotId.equals(bot)
                || !MESSAGE_TIME.matcher(messageTime).matches() || !alert.matches()) return reply(200, "IGNORED");
        String thread = event.has("thread_ts") ? text(event, "thread_ts") : messageTime;
        if (!MESSAGE_TIME.matcher(thread).matches()) return reply(200, "IGNORED");

        String queue = alert.group(1);
        var route = jdbc.query("""
                SELECT a.service_key,e.environment_key,r.client_scope
                FROM slack_alert_routes r JOIN applications a ON a.id=r.application_id
                JOIN environments e ON e.id=a.environment_id
                WHERE r.workspace_id=? AND r.channel_id=? AND r.bot_id=? AND r.queue_key=?
                    AND r.enabled=true AND a.enabled=true AND e.enabled=true AND a.mode='MOCK'
                    AND NOT EXISTS (SELECT 1 FROM global_settings
                        WHERE setting_key='emergency-disable' AND value_json <> CAST('false' AS JSON))
                """, (rs, row) -> new Route(rs.getString(1), rs.getString(2), rs.getString(3)),
                workspace, channel, bot, queue).stream().findFirst();
        if (route.isEmpty()) return reply(200, "IGNORED");
        var scope = route.get();
        var occurrence = Instant.ofEpochSecond(Long.parseLong(messageTime.substring(0, messageTime.indexOf('.'))),
                Long.parseLong(messageTime.substring(messageTime.indexOf('.') + 1)) * 1_000);
        if (occurrence.isAfter(received.plusSeconds(300))) return reply(200, "IGNORED");
        String id = digest(workspace + ":" + channel + ":" + messageTime);
        var normalized = new OperationalEvent(1, id, "mock-slack", id, "DLQ_NOTIFICATION",
                scope.service(), scope.environment(), occurrence, received, null, scope.client(),
                Map.of("queueName", queue, "messageCount", Integer.parseInt(alert.group(2)),
                        "workspaceId", workspace, "channelId", channel, "threadTs", thread));
        return reply(200, inbox.accept(normalized).name());
    }

    private static boolean validId(String value, String prefix) {
        return value.startsWith(prefix) && ID.matcher(value).matches();
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        return value.isTextual() ? value.textValue() : "";
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Event deduplication unavailable", unavailable);
        }
    }

    private static ResponseEntity<Map<String, String>> reply(int status, String code) {
        return ResponseEntity.status(status).body(Map.of("status", code));
    }
}
