package com.qcs.oncall.core.investigation;

import com.qcs.oncall.api.contract.log.LogSearchProvider;
import com.qcs.oncall.api.contract.log.LogSearchProvider.ErrorGroup;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Search;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class ScopedLogSearch {
    public enum Status { SUCCESS, NO_DATA, DISABLED, FORBIDDEN, MISSING, UNAVAILABLE, INVALID_CONFIG, REVOKED }
    public record Finding(String fingerprint, ErrorGroup errors) {}
    public record Result(Status status, List<Finding> findings) {
        public Result { findings = List.copyOf(findings); }
    }

    private final PolicyGate gate;
    private final DispatchAdmission admission;
    private final Map<String, LogSearchProvider> providers;

    public ScopedLogSearch(PolicyGate gate, DispatchAdmission admission, List<LogSearchProvider> implementations) {
        this.gate = gate;
        this.admission = admission;
        var registered = new HashMap<String, LogSearchProvider>();
        for (var provider : implementations) {
            if (registered.putIfAbsent(provider.typeKey(), provider) != null) {
                throw new IllegalArgumentException("Duplicate log provider");
            }
        }
        providers = Map.copyOf(registered);
    }

    public Result search(Search search) {
        try {
            return admission.run(() -> execute(search));
        } catch (RuntimeException failure) {
            return empty(Status.UNAVAILABLE);
        }
    }

    private Result execute(Search search) {
        var request = search.execution();
        var before = gate.authorize(request);
        if (!before.allowed()) return empty(Status.valueOf(before.status().name()));
        var provider = providers.get(before.snapshot().typeKey());
        if (provider == null) return empty(Status.MISSING);
        if (provider.schemaVersion() != before.snapshot().schemaVersion()) return empty(Status.INVALID_CONFIG);
        var groups = provider.search(search, before.snapshot());
        var after = gate.authorize(request);
        if (!after.allowed() || !before.snapshot().equals(after.snapshot())) return empty(Status.REVOKED);
        if (groups == null || groups.size() > search.limit() || groups.stream().anyMatch(group ->
                group == null || group.lastSeen().isBefore(search.from()) || !group.lastSeen().isBefore(search.to()))) {
            return empty(Status.INVALID_CONFIG);
        }
        if (groups.isEmpty()) return empty(Status.NO_DATA);
        return new Result(Status.SUCCESS, groups.stream().map(errors -> new Finding(fingerprint(search, errors), errors)).toList());
    }

    private static String fingerprint(Search search, ErrorGroup errors) {
        var scope = search.execution();
        String value = String.join(":", "v1", scope.environment(), scope.service(), scope.clientScope(),
                errors.component(), errors.code().name());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Fingerprint algorithm unavailable", unavailable);
        }
    }

    private static Result empty(Status status) {
        return new Result(status, List.of());
    }
}
