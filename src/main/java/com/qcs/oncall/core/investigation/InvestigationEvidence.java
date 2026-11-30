package com.qcs.oncall.core.investigation;

import com.qcs.oncall.api.contract.ai.IntelligenceProvider.Evidence;
import java.util.LinkedHashMap;
import java.util.List;

public final class InvestigationEvidence {
    public static List<Evidence> from(List<ScopedLogSearch.Finding> findings) {
        var evidence = new LinkedHashMap<String, Evidence>();
        for (var item : findings) {
            if (!item.fingerprint().matches("[a-f0-9]{64}")) continue;
            var errors = item.errors();
            String id = "log-" + item.fingerprint();
            evidence.putIfAbsent(id, new Evidence(id, errors.code().name() + " count=" + errors.count(),
                    "synthetic-log", errors.lastSeen()));
            if (evidence.size() == 50) break;
        }
        return List.copyOf(evidence.values());
    }

    private InvestigationEvidence() {}
}
