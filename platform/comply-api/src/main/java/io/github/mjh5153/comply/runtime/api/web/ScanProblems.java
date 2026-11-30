package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps scan error codes to problem responses: fixed titles, never a cause or request content (OBS-03, DATA-32). */
@RestControllerAdvice(assignableTypes = {ContextController.class, ScopeController.class, ScanController.class,
        AdminScanController.class, OutboxDrainController.class, DispositionController.class,
        TenantLifecycleController.class, DerivedStateController.class})
@Implements({"SCAN-07", "OBS-03", "DATA-31"})
public final class ScanProblems {
    private static final String RETRY_AFTER_SECONDS = "30";

    @ExceptionHandler(ScanException.class)
    ResponseEntity<Map<String, Object>> scanFailed(ScanException e) {
        return of(e.error());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, Object>> unreadable(Exception e) {
        return of(ScanError.INVALID_REQUEST);
    }

    public static ResponseEntity<Map<String, Object>> of(ScanError error) {
        if (error == ScanError.SCAN_RULE_INVALID || error == ScanError.PINNED_VERSION_MISSING) {
            // Worker failure codes are never returned to a tenant: the response is the generic internal error.
            return internal();
        }
        Map<String, Object> body = Problems.body(error.status(), error.code().toLowerCase(Locale.ROOT).replace('_', '-'),
                title(error));
        body.put("code", error.code());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(error.status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (error == ScanError.ADMISSION_LIMIT) {
            response.header("Retry-After", RETRY_AFTER_SECONDS);
        }
        return response.body(body);
    }

    /** The generic 500: no scan code, no worker title and nothing of the cause. */
    static ResponseEntity<Map<String, Object>> internal() {
        return ResponseEntity.status(500).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Problems.body(500, "internal-error", "The request could not be completed"));
    }

    static String title(ScanError error) {
        switch (error) {
            case TENANT_ID_NOT_ALLOWED:
                return "Tenant is derived from the authenticated identity and must not be sent";
            case IDEMPOTENCY_KEY_REQUIRED:
                return "An Idempotency-Key header is required";
            case INVALID_REQUEST:
                return "The request is not valid for this endpoint";
            case CONTEXT_NOT_FOUND:
                return "No such operating context";
            case SCOPE_NOT_FOUND:
                return "No such assessment scope";
            case SCAN_NOT_FOUND:
                return "No such scan";
            case SCOPE_CONTEXT_MISMATCH:
                return "The scope is pinned to a different operating context";
            case FACT_UNDEFINED:
                return "A fact is not defined at that version";
            case FACT_NOT_REQUIRED:
                return "A fact is not needed by any published rule or named use case";
            case FACT_VALUE_INVALID:
                return "A fact value does not match the fact's type";
            case NO_PUBLISHED_RULESET:
                return "No ruleset is published";
            case IDEMPOTENCY_KEY_REUSED:
                return "The idempotency key was used with a different request";
            case ADMISSION_LIMIT:
                return "Too many scans are in progress";
            case RESULT_NOT_READY:
                return "The scan has no result yet";
            case SCAN_TERMINAL:
                return "The scan has already finished";
            case NOT_OPERATOR:
                return "Only the operator may call this endpoint";
            case RELAY_NOT_CONFIGURED:
                return "The outbox relay is not configured";
            default:
                throw new IllegalArgumentException("unmapped code");
        }
    }
}
