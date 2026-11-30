package io.github.mjh5153.comply.runtime.worker;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.ScanCommandAuthenticator;
import io.github.mjh5153.comply.observability.Traceparents;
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
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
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
@Implements({"REL-06", "REL-10", "TF-09", "OBS-11", "FR-14", "GCP-12"})
class PushController {
    static final String PATH = "/internal/pubsub/scan-commands";

    private static final Logger LOG = LoggerFactory.getLogger(PushController.class);

    private final PushAuthenticator pushAuthenticator;
    private final ScanMessageCodec codec;
    private final ScanCommandAuthenticator commandAuthenticator;
    private final ScanExecution execution;
    private final ScanTelemetry telemetry;
    private final ObjectMapper mapper;
    private final Tracer tracer;
    private final Propagator propagator;

    /** A decoded push: the command, the valid traceparent attribute if any, and the delivery attempt. */
    private record Decoded(ScanRequested message, String traceparent, int deliveryAttempt) {
    }

    PushController(PushAuthenticator pushAuthenticator, ScanMessageCodec codec,
            ScanCommandAuthenticator commandAuthenticator, ScanExecution execution, ScanTelemetry telemetry,
            ObjectMapper mapper, Tracer tracer, Propagator propagator) {
        this.pushAuthenticator = pushAuthenticator;
        this.codec = codec;
        this.commandAuthenticator = commandAuthenticator;
        this.execution = execution;
        this.telemetry = telemetry;
        this.mapper = mapper;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @PostMapping(PATH)
    ResponseEntity<Void> push(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody(required = false) String body) {
        if (!pushAuthenticator.accept(authorization)) {
            return ResponseEntity.status(403).build();
        }
        Optional<Decoded> decodedMessage = decode(body);
        if (decodedMessage.isEmpty()) {
            return respond(DeliveryOutcome.POISON, null);
        }
        Decoded decoded = decodedMessage.get();
        ScanRequested scanRequested = decoded.message();
        DeliveryOutcome outcome;
        long startedAt = System.nanoTime();
        try {
            AuthenticatedPrincipal principal = commandAuthenticator
                    .authenticate(ScanCommandAuthenticator.PREFIX + scanRequested.tenant().value())
                    .orElseThrow(() -> new IllegalStateException("scan command principal"));
            Span span = decoded.traceparent() == null
                    ? tracer.nextSpan().name("scan.deliver")
                    : propagator.extract(Map.of("traceparent", decoded.traceparent()), Map::get)
                            .name("scan.deliver").start();
            try (Tracer.SpanInScope scope = tracer.withSpan(span.start())) {
                outcome = TenantContext.callAs(principal,
                        () -> execution.handle(scanRequested, decoded.deliveryAttempt()));
            } finally {
                span.end();
            }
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
    private Optional<Decoded> decode(String body) {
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
            String traceparent = text(attributes, "traceparent");
            return Optional.of(new Decoded(codec.decode(payload),
                    Traceparents.valid(traceparent) ? traceparent : null, deliveryAttempt(envelope)));
        } catch (ScanMessageRejected | IllegalArgumentException | java.io.IOException e) {
            return Optional.empty();
        }
    }

    /** The Pub/Sub delivery attempt from the envelope root, 1 when absent or below 1 (FR-14 retries). */
    private static int deliveryAttempt(JsonNode envelope) {
        return Math.max(envelope.path("deliveryAttempt").asInt(1), 1);
    }

    private static String text(JsonNode node, String member) {
        JsonNode value = node.get(member);
        return value != null && value.isTextual() ? value.textValue() : null;
    }
}
