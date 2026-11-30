package com.qcs.oncall.app.scheduling;

import com.qcs.oncall.app.security.MockOperationAuthorization;
import com.qcs.oncall.app.monitoring.HttpWindowRecorder;
import com.qcs.oncall.app.monitoring.LogWindowRecorder;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import java.util.ArrayList;
import com.qcs.oncall.core.feature.PollingCoordinator;
import org.springframework.scheduling.annotation.Scheduled;

public final class MockPollingScheduler {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(MockPollingScheduler.class);
    private final PollingCoordinator coordinator;
    private final MockOperationAuthorization authorization;
    private final String actor;
    private final HttpWindowRecorder windows;
    private final LogWindowRecorder logs;

    public MockPollingScheduler(PollingCoordinator coordinator, MockOperationAuthorization authorization, String actor, HttpWindowRecorder windows, LogWindowRecorder logs) {
        if (!actor.matches("[A-Za-z0-9@._:-]{1,128}")) {
            throw new IllegalArgumentException("Invalid mock polling identity");
        }
        this.coordinator = coordinator;
        this.authorization = authorization;
        this.actor = actor;
        this.windows = windows;
        this.logs = logs;
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void poll() {
        var metrics = new ArrayList<ExecutionRequest>();
        var searches = new ArrayList<ExecutionRequest>();
        for (var request : authorization.pollingRequests(actor)) {
            if (Template.PERIODIC_ERRORS.operation().equals(request.operation())) searches.add(request);
            else metrics.add(request);
        }
        try {
            windows.record(coordinator.tick(metrics));
        } catch (RuntimeException failure) {
            LOG.warn("Synthetic HTTP monitoring tick could not finish ({})", failure.getClass().getSimpleName());
        }
        for (var request : searches) {
            try {
                logs.poll(request);
            } catch (RuntimeException failure) {
                LOG.warn("Synthetic log monitoring job could not finish ({})", failure.getClass().getSimpleName());
            }
        }
    }
}
