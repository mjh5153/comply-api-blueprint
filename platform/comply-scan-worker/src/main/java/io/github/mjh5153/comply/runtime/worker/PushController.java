package io.github.mjh5153.comply.runtime.worker;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.ScanCommandAuthenticator;
import io.github.mjh5153.comply.runtime.worker.security.PushAuthenticator;
import io.github.mjh5153.comply.scan.application.DeliveryOutcome;
import io.github.mjh5153.comply.scan.application.ScanExecution;
import io.github.mjh5153.comply.scan.application.ScanMessageRejected;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Pub/Sub push endpoint for scan.requested. One request carries one message and runs at most one scan (REL-10).
 * The answer is the whole contract with Pub/Sub: 204 acknowledges, 503 asks for a redelivery, 400 marks a message that
 * can never succeed (REL-06), and 403 refuses a caller that is not the subscription. No response has a body and
 * nothing of the payload is logged (OBS-03, DATA-32). A delivery that completes a scan is timed as the end_to_end
 * stage (OBS-11): the message carries no accept time, so this is the worker's handling time for that delivery.
 */
@RestController
@Implements({"REL-06", "REL-10", "TF-09", "OBS-11", "FR-14"})
class PushController {
    static final String PATH = "/internal/pubsub/scan-commands";

    private static final Logger LOG = LoggerFactory.getLogger(PushController.class);

    private final PushAuthenticator pushAuthenticator;
    private final ScanMessageCodec codec;
    private final ScanCommandAuthenticator commandAuthenticator;
    private final ScanExecution execution;
    private final ScanTelemetry telemetry;
    private final ObjectMapper mapper;

    PushController(PushAuthenticator pushAuthenticator, ScanMessageCodec codec,
            ScanCommandAuthenticator commandAuthenticator, ScanExecution execution, ScanTelemetry telemetry,
            ObjectMapper mapper) {
        this.pushAuthenticator = pushAuthenticator;
        this.codec = codec;
        this.commandAuthenticator = commandAuthenticator;
        this.execution = execution;
        this.telemetry = telemetry;
        this.mapper = mapper;
    }

    @PostMapping(PATH)
    ResponseEntity<Void> push(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody(required = false) String body) {
        if (!pushAuthenticator.accept(authorization)) {
            return ResponseEntity.status(403).build();
        }
        Optional<ScanRequested> message = decode(body);
        if (message.isEmpty()) {
            return respond(DeliveryOutcome.POISON, null);
        }
        ScanRequested scanRequested = message.get();
        DeliveryOutcome outcome;
        int attempt = deliveryAttempt(body);
        long startedAt = System.nanoTime();
        try {
            AuthenticatedPrincipal principal = commandAuthenticator
                    .authenticate(ScanCommandAuthenticator.PREFIX + scanRequested.tenant().value())
                    .orElseThrow(() -> new IllegalStateException("scan command principal"));
            outcome = TenantContext.callAs(principal, () -> execution.handle(scanRequested, attempt));
        } catch (RuntimeException e) {
            // handle never throws; this covers only a failure to bind the tenant. Ask for a redelivery.
            LOG.warn("scan delivery failed",
                    kv("event", "scan.delivery.failed"),
                    kv("scan_id", scanRequested.scanId()),
                    kv("error_type", e.getClass().getSimpleName()));
            outcome = DeliveryOutcome.TRANSIENT;
        }
        if (outcome == DeliveryOutcome.PROCESSED) {
            telemetry.stage("end_to_end", Duration.ofNanos(System.nanoTime() - startedAt));
        }
        return respond(outcome, scanRequested);
    }

    private ResponseEntity<Void> respond(DeliveryOutcome outcome, ScanRequested message) {
        telemetry.delivery(outcome.metricTag());
        if (message != null) {
            LOG.info("scan delivery",
                    kv("event", "scan.delivery"),
                    kv("scan_id", message.scanId()),
                    kv("outcome", outcome.metricTag()));
        } else {
            LOG.warn("scan delivery refused",
                    kv("event", "scan.delivery"),
                    kv("outcome", outcome.metricTag()));
        }
        return ResponseEntity.status(outcome.status()).build();
    }

    /** The scan.requested inside the push envelope, or empty for anything that can never become one (poison). */
    private Optional<ScanRequested> decode(String body) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode envelope = mapper.readTree(body);
            JsonNode message = envelope == null ? null : envelope.get("message");
            if (message == null || !message.isObject()) {
                return Optional.empty();
            }
            JsonNode attributes = message.get("attributes");
            if (attributes == null || !ScanRequested.EVENT_TYPE.equals(text(attributes, "eventType"))
                    || !Integer.toString(ScanRequested.SCHEMA_VERSION).equals(text(attributes, "schemaVersion"))) {
                return Optional.empty();
            }
            JsonNode data = message.get("data");
            if (data == null || !data.isTextual()) {
                return Optional.empty();
            }
            String payload = new String(Base64.getDecoder().decode(data.textValue()), StandardCharsets.UTF_8);
            return Optional.of(codec.decode(payload));
        } catch (ScanMessageRejected | IllegalArgumentException | java.io.IOException e) {
            return Optional.empty();
        }
    }

    /** The Pub/Sub delivery attempt from the envelope root, 1 when absent or below 1 (FR-14 retries). */
    private int deliveryAttempt(String body) {
        try {
            int attempt = mapper.readTree(body).path("deliveryAttempt").asInt(1);
            return Math.max(attempt, 1);
        } catch (java.io.IOException e) {
            return 1;
        }
    }

    private static String text(JsonNode node, String member) {
        JsonNode value = node.get(member);
        return value != null && value.isTextual() ? value.textValue() : null;
    }
}
