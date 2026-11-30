package com.qcs.oncall.app.web;

import com.qcs.oncall.api.contract.policy.PolicyStore;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = {MockAdminController.class, MockInvestigationController.class, MockDependencyController.class, MockHealthController.class, MockReleaseController.class, MockOperationsController.class})
class MockAdminErrors {
    record Error(String code, String message, String requestId, Map<String, String> fieldErrors) {}

    @ExceptionHandler(AdminRequestException.class)
    ResponseEntity<Error> authorization(AdminRequestException failure, HttpServletRequest request) {
        return response(failure.status, failure.code, request);
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class,
            ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Error> invalid(HttpServletRequest request) {
        return response(400, "INVALID_REQUEST", request);
    }

    @ExceptionHandler(com.qcs.oncall.app.operations.OperationsAccess.Denied.class)
    ResponseEntity<Error> operationsDenied(HttpServletRequest request) {
        return response(403, "FORBIDDEN", request);
    }

    @ExceptionHandler({ApplicationRepository.MissingReference.class, ConnectorRepository.Missing.class,
            com.qcs.oncall.app.operations.JdbcIncidentOperations.Missing.class})
    ResponseEntity<Error> missing(HttpServletRequest request) {
        return response(404, "NOT_FOUND", request);
    }

    @ExceptionHandler({ApplicationRepository.AlreadyRegistered.class, ApplicationRepository.RevisionConflict.class,
            ConnectorRepository.Conflict.class, ConnectorRepository.Duplicate.class,
            EnvironmentRepository.RevisionConflict.class, PolicyStore.Conflict.class, DuplicateKeyException.class,
            com.qcs.oncall.api.contract.release.ReleaseEvidence.Store.Conflict.class,
            com.qcs.oncall.core.operations.IncidentLifecycle.Conflict.class,
            com.qcs.oncall.app.monitoring.LogCheckpoints.Conflict.class})
    ResponseEntity<Error> conflict(HttpServletRequest request) {
        return response(409, "CONFLICT", request);
    }

    @ExceptionHandler({org.springframework.dao.DataAccessException.class,
            org.springframework.transaction.TransactionException.class, IllegalStateException.class})
    ResponseEntity<Error> unavailable(HttpServletRequest request) {
        return response(503, "UNAVAILABLE", request);
    }

    private ResponseEntity<Error> response(int status, String code, HttpServletRequest request) {
        String message = switch (status) {
            case 400 -> "Invalid request fields";
            case 403 -> "Access to the requested scope is forbidden";
            case 404 -> "Resource not found";
            case 409 -> "Resource already exists or revision changed";
            case 429 -> "Operation limit reached";
            default -> "Service unavailable";
        };
        return ResponseEntity.status(status).body(new Error(code, message,
                (String) request.getAttribute(MockAdminAccess.REQUEST_ID), Map.of()));
    }
}
