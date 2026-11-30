package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps lifecycle error codes to problem responses: fixed titles, never a cause or a record (OBS-03, DATA-32). */
// The whole web package: TENANT_NOT_ACTIVE is raised by an interceptor in front of every tenant controller.
@RestControllerAdvice(basePackageClasses = DispositionController.class)
@Implements({"DEC-DISPOSER-ROLE", "OBS-03", "DATA-32"})
public final class LifecycleProblems {
    @ExceptionHandler(LifecycleException.class)
    ResponseEntity<Map<String, Object>> failed(LifecycleException e) {
        return of(e.error());
    }

    static ResponseEntity<Map<String, Object>> of(LifecycleError error) {
        Map<String, Object> body = Problems.body(error.status(), error.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                title(error));
        body.put("code", error.name());
        return ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    static String title(LifecycleError error) {
        switch (error) {
            case DISPOSER_NOT_CONFIGURED:
                return "The disposer database is not configured";
            case RETENTION_FAILED:
                return "The retention run did not complete for every tenant";
            case DERIVED_STATE_CHECK_FAILED:
                return "The derived-state check did not complete";
            case LEGAL_HOLD:
                return "A legal hold is active";
            case OPERATOR_TENANT_NOT_DELETABLE:
                return "The operator tenant cannot be deleted";
            case TENANT_NOT_ACTIVE:
                return "The tenant is not active";
            case TENANT_NOT_FOUND:
                return "The tenant was not found";
            case HOLD_NOT_FOUND:
                return "The legal hold was not found";
            case DELETION_NOT_FOUND:
                return "No deletion is in progress for the tenant";
            case INVALID_REQUEST:
            default:
                return "The request is invalid";
        }
    }
}
