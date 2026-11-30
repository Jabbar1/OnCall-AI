package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.release.ReleaseEvidence.Change;
import com.qcs.oncall.api.contract.release.ReleaseEvidence.CodeDiff;
import java.util.List;

public final class MockGitDiff implements CodeDiff {
    @Override
    public List<Change> compare(String previousSha, String currentSha) {
        if (!previousSha.matches("[a-f0-9]{40}") || !currentSha.matches("[a-f0-9]{40}")) {
            throw new IllegalArgumentException("Full immutable SHAs required");
        }
        return previousSha.equals(currentSha) ? List.of() : List.of(new Change("fixture/Processor.java", 4, 2));
    }
}
