package com.qcs.oncall.ai.mock;

import com.qcs.oncall.api.contract.ai.IntelligenceProvider;
import java.util.List;

public final class MockIntelligenceProvider implements IntelligenceProvider {
    @Override
    public InvestigationResult investigate(InvestigationContext context) {
        var result = new InvestigationResult(1, context.investigationId(),
                "Synthetic investigation recorded " + context.evidence().size() + " evidence items.",
                RootCauseStatus.UNKNOWN, List.of(), List.of(), List.of(),
                List.of("Root cause has not been verified"), List.of(), true);
        result.validateAgainst(context);
        return result;
    }
}
