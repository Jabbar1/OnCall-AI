package com.qcs.oncall.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.ai.mock.MockIntelligenceProvider;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider.*;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MockIntelligenceProviderTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void exampleRequestAndMockResultRoundTripWithoutUnsupportedClaims() throws Exception {
        var context = json.readValue(Path.of("examples/ai-request.json").toFile(), InvestigationContext.class);
        assertEquals(context, json.readValue(json.writeValueAsString(context), InvestigationContext.class));
        var mock = new MockIntelligenceProvider();
        var result = mock.investigate(context);
        assertEquals(result, mock.investigate(context));
        assertEquals(RootCauseStatus.UNKNOWN, result.rootCauseStatus());
        assertTrue(result.requiresHumanValidation());
        assertTrue(result.hypotheses().isEmpty());
        assertFalse(result.summary().contains(context.evidence().getFirst().summary()));
        assertEquals(result, json.readValue(json.writeValueAsString(result), InvestigationResult.class));
    }

    @Test
    void rejectsUnknownVersionsScopesAndEvidence() throws Exception {
        var file = Path.of("examples/ai-request.json").toFile();
        var input = json.readTree(file);
        var context = json.treeToValue(input, InvestigationContext.class);
        ((com.fasterxml.jackson.databind.node.ObjectNode) input).put("schemaVersion", 2);
        assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,
                () -> json.treeToValue(input, InvestigationContext.class));
        var unsupported = new InvestigationResult(1, context.investigationId(), "Test",
                RootCauseStatus.SUSPECTED, List.of(new Hypothesis("Test", List.of("fake"), Confidence.LOW)),
                List.of(), List.of(), List.of(), List.of(), true);
        assertThrows(IllegalArgumentException.class, () -> unsupported.validateAgainst(context));
        var crossScope = new InvestigationResult(1, context.investigationId(), "Test",
                RootCauseStatus.UNKNOWN, List.of(), List.of(), List.of("other"), List.of(), List.of(), true);
        assertThrows(IllegalArgumentException.class, () -> crossScope.validateAgainst(context));
    }
}
