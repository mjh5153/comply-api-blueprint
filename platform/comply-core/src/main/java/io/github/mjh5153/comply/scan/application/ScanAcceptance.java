package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.PredicateEvaluator;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanRepository.AcceptCommand;
import io.github.mjh5153.comply.scan.application.port.ScanRepository.AcceptOutcome;
import io.github.mjh5153.comply.scan.application.port.ScanRepository.Kind;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScanFingerprint;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Accepts a scan: pins every version, fingerprints the inputs, and records the scan with its outbox row in one
 * transaction. Publishing runs only after that commit, so a publisher failure cannot undo an acceptance (NFR-05,
 * ARCH-19, SCAN-13).
 */
@Implements({"FR-09", "NFR-05", "ARCH-19", "SCAN-01", "SCAN-09", "SCAN-10", "SCAN-12", "SCAN-13", "REL-11", "AC-07",
        "AC-08", "ING-22", "DATA-37", "DEC-RELAY"})
public final class ScanAcceptance {
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9._:-]{8,128}$");

    private final ContextRepository contexts;
    private final ScopeRepository scopes;
    private final PublishedRulesetReader reader;
    private final ScanRepository scans;
    private final ScanMessageCodec codec;
    private final OutboxRelay relay;
    private final ScanTelemetry telemetry;
    private final ScanSettings settings;
    private final Clock clock;

    public ScanAcceptance(ContextRepository contexts, ScopeRepository scopes, PublishedRulesetReader reader,
                          ScanRepository scans, ScanMessageCodec codec, OutboxRelay relay, ScanTelemetry telemetry,
                          ScanSettings settings, Clock clock) {
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.reader = Objects.requireNonNull(reader, "reader");
        this.scans = Objects.requireNonNull(scans, "scans");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.relay = Objects.requireNonNull(relay, "relay");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public AcceptOutcome accept(AcceptRequest request) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        String key = request.idempotencyKey();
        Instant now = clock.instant();
        UUID scanId = UUID.randomUUID();
        ContentHash requestHash;
        Scan scan;
        OutboxEvent event;
        try {
            if (key == null || !KEY.matcher(key).matches()) {
                throw new ScanException(ScanError.IDEMPOTENCY_KEY_REQUIRED);
            }
            OperatingContextVersion context = contexts.find(request.contextVersionId())
                    .orElseThrow(() -> new ScanException(ScanError.CONTEXT_NOT_FOUND));
            AssessmentScopeVersion scope = scopes.find(request.scopeVersionId())
                    .orElseThrow(() -> new ScanException(ScanError.SCOPE_NOT_FOUND));
            if (!scope.contextVersionId().equals(request.contextVersionId())) {
                throw new ScanException(ScanError.SCOPE_CONTEXT_MISMATCH);
            }
            PublishedPointer pointer = reader.current()
                    .orElseThrow(() -> new ScanException(ScanError.NO_PUBLISHED_RULESET));
            PinnedVersions pinned = new PinnedVersions(pointer.catalog(), pointer.ruleset(),
                    PredicateEvaluator.ENGINE_VERSION, null, null, null);
            ContentHash fingerprint = ScanFingerprint.of(tenant, context.contentHash(), scope.contentHash(),
                    request.options(), pinned);
            requestHash = ScanFingerprint.requestHash(request.contextVersionId(), request.scopeVersionId(),
                    request.options());
            scan = Scan.accepted(tenant, scanId, request.contextVersionId(), request.scopeVersionId(), pinned,
                    fingerprint, request.options().hash(), now);
            event = new OutboxEvent(tenant, UUID.randomUUID(), ScanRequested.EVENT_TYPE,
                    ScanRequested.SCHEMA_VERSION,
                    codec.encode(new ScanRequested(ScanRequested.SCHEMA_VERSION, scanId, tenant, fingerprint)), now);
        } catch (ScanException e) {
            telemetry.request("rejected", e.error().code().toLowerCase(Locale.ROOT));
            throw e;
        }

        AcceptOutcome outcome = scans.accept(new AcceptCommand(scan, key, requestHash, event, settings.expiry(), now));
        Kind kind = outcome.kind();
        if (kind == Kind.KEY_REUSED) {
            telemetry.request("rejected", "idempotency_key_reused");
            throw new ScanException(ScanError.IDEMPOTENCY_KEY_REUSED);
        }
        if (kind == Kind.ADMISSION_LIMIT) {
            telemetry.request("rejected", "admission_limit");
            telemetry.admissionRefused(tenant, outcome.tenantActive(), outcome.globalActive());
            throw new ScanException(ScanError.ADMISSION_LIMIT);
        }
        if (kind == Kind.ACCEPTED) {
            telemetry.request("accepted", "none");
            telemetry.admitted(outcome.tenantActive(), outcome.globalActive());
            relay.fastPath(event, outcome.scan());
        } else {
            telemetry.request("deduplicated", "none");
        }
        return outcome;
    }
}
