package io.github.mjh5153.comply.normalization.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.application.port.NormalizationTelemetry;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Normalizes the latest stored artifact of every enabled source's requests, one at a time (ING-14). Unchanged content
 * under the same parser and schema version is reused, never reprocessed (REL-07, INV-11); new content or a new version
 * writes new rows and leaves old ones alone (INV-12). Every document is validated before anything is written (FR-05);
 * a success writes the run, its units and a {@code DRAFT_PARSED} draft in one transaction (AGT-02), and any failure
 * writes only a FAILED run with a fixed reason. No RuntimeException and no StackOverflowError escapes {@link #run()}: one artifact's failure never
 * stops the next. Other Errors, such as OutOfMemoryError, propagate to the caller, which must contain them.
 */
@Implements({"ING-14", "REL-07", "INV-11", "INV-12", "FR-05", "NORM-10", "AGT-02"})
public final class NormalizationService {
    private final SourceRegistry registry;
    private final SourceCheckRepository checks;
    private final RawArtifactStore store;
    private final SourceLock lock;
    private final Map<ParserId, ArtifactParser> parsers;
    private final Map<ParserId, DocumentBuilder> builders;
    private final CanonicalValidator validator;
    private final NormalizationRepository repository;
    private final NormalizationTelemetry telemetry;
    private final Clock clock;

    public NormalizationService(SourceRegistry registry, SourceCheckRepository checks, RawArtifactStore store,
            SourceLock lock, List<ArtifactParser> parsers, List<DocumentBuilder> builders,
            CanonicalValidator validator, NormalizationRepository repository, NormalizationTelemetry telemetry,
            Clock clock) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.checks = Objects.requireNonNull(checks, "checks");
        this.store = Objects.requireNonNull(store, "store");
        this.lock = Objects.requireNonNull(lock, "lock");
        this.parsers = byId(parsers, ArtifactParser::id);
        this.builders = byId(builders, DocumentBuilder::id);
        this.validator = Objects.requireNonNull(validator, "validator");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.clock = Objects.requireNonNull(clock, "clock");
        for (SourceDefinition source : registry.enabled()) {
            ParserId id = parserOf(source);
            if (!this.parsers.containsKey(id) || !this.builders.containsKey(id)) {
                throw new IllegalArgumentException("no parser and builder for " + id.wireName());
            }
        }
    }

    /** A request whose last stored check could not be read; {@code errorType} is a simple class name. */
    public record Unread(SourceId sourceId, String requestKey, String errorType) {
    }

    public record Result(List<NormalizationReport> reports, List<Unread> unread) {
        public Result {
            reports = List.copyOf(reports);
            unread = List.copyOf(unread);
        }
    }

    public Result run() {
        List<NormalizationReport> reports = new ArrayList<>();
        List<Unread> unread = new ArrayList<>();
        for (SourceDefinition source : registry.enabled()) {
            ParserId parserId = parserOf(source);
            for (SourceRequest request : source.requests()) {
                Optional<StoredCheck> stored;
                try {
                    stored = checks.lastStored(source.sourceId(), request.key());
                } catch (RuntimeException e) {
                    unread.add(new Unread(source.sourceId(), request.key(), e.getClass().getSimpleName()));
                    continue;
                }
                if (stored.isEmpty()) {
                    continue; // nothing stored for this request yet
                }
                Artifact artifact = new Artifact(source, request.key(), stored.get(),
                        ReuseKey.current(stored.get().sha256(), parserId));
                reports.add(telemetry.observe(source, request.key(), artifact::process));
            }
        }
        return new Result(reports, unread);
    }

    private static ParserId parserOf(SourceDefinition source) {
        return ParserId.fromWire(source.parser()).orElseThrow(() -> new IllegalArgumentException(
                "unknown parser " + source.parser() + " for " + source.sourceId().value()));
    }

    private static <T> Map<ParserId, T> byId(List<T> items, Function<T, ParserId> id) {
        Map<ParserId, T> map = new EnumMap<>(ParserId.class);
        for (T item : items) {
            if (map.put(id.apply(item), item) != null) {
                throw new IllegalArgumentException("two implementations for " + id.apply(item).wireName());
            }
        }
        return map;
    }

    /** One stored artifact's work. */
    private final class Artifact {
        private final SourceDefinition source;
        private final String requestKey;
        private final StoredCheck stored;
        private final ReuseKey key;
        private Instant started;

        Artifact(SourceDefinition source, String requestKey, StoredCheck stored, ReuseKey key) {
            this.source = source;
            this.requestKey = requestKey;
            this.stored = stored;
            this.key = key;
        }

        NormalizationReport process() {
            started = clock.instant();
            try {
                if (repository.hasSucceeded(key)) {
                    return report(NormalizationOutcome.REUSED, null, null, null);
                }
                Optional<SourceLock.Held> held = lock.tryLock(key.lockKey());
                if (held.isEmpty()) {
                    return report(NormalizationOutcome.LOCKED_ELSEWHERE, null, null, null);
                }
                try (SourceLock.Held ignored = held.get()) {
                    // Re-read under the lock: another execution may have finished this key in between.
                    if (repository.hasSucceeded(key)) {
                        return report(NormalizationOutcome.REUSED, null, null, null);
                    }
                    return normalizeAndRecord();
                }
            } catch (RuntimeException | StackOverflowError e) {
                // The run table or the lock could not be read; nothing was written for this artifact.
                return report(NormalizationOutcome.UNRECORDED, null, null, e.getClass().getSimpleName());
            }
        }

        private NormalizationReport normalizeAndRecord() {
            UUID runId = UUID.randomUUID();
            NormalizedDocument document;
            try {
                document = normalize();
            } catch (NormalizationException e) {
                return recordFailure(runId, e.failure(), null);
            } catch (RuntimeException | StackOverflowError e) {
                return recordFailure(runId, NormalizationFailure.INTERNAL_ERROR, e.getClass().getSimpleName());
            }
            Optional<CatalogDraft> draft;
            try {
                NormalizationRun run = NormalizationRun.succeeded(runId, source.sourceId(), requestKey, key,
                        registry.hash(), document, RecordedInstant.now(clock));
                draft = repository.recordSuccess(run, document);
            } catch (RuntimeException e) {
                // The transaction rolled back. Reusing the run id means an ambiguous commit cannot also gain a
                // FAILED row: that insert would collide and be reported UNRECORDED.
                return recordFailure(runId, NormalizationFailure.INTERNAL_ERROR, e.getClass().getSimpleName());
            }
            if (draft.isEmpty()) {
                return report(NormalizationOutcome.REUSED, null, null, null); // another execution recorded it first
            }
            return report(NormalizationOutcome.SUCCEEDED, null, document, null);
        }

        private NormalizedDocument normalize() throws NormalizationException {
            ParserId parserId = key.parserId();
            Optional<InputStream> opened;
            try {
                opened = store.open(new ArtifactKey(source.authority(), source.sourceId(), key.contentHash())
                        .artifactName());
            } catch (ArtifactStoreException e) {
                throw new NormalizationException(NormalizationFailure.ARTIFACT_UNREADABLE);
            }
            if (opened.isEmpty()) {
                throw new NormalizationException(NormalizationFailure.ARTIFACT_UNREADABLE);
            }
            ParsedSource parsed;
            try (InputStream in = opened.get()) {
                parsed = parsers.get(parserId).parse(in);
            } catch (IOException e) {
                throw new NormalizationException(NormalizationFailure.ARTIFACT_UNREADABLE); // only close() lands here
            }
            NormalizedDocument document = builders.get(parserId).build(parsed,
                    new BuildContext(source.sourceId(), requestKey, stored.sourceStatedAt()));
            validator.validate(parserId, document);
            return document;
        }

        private NormalizationReport recordFailure(UUID runId, NormalizationFailure reason, String errorType) {
            try {
                repository.recordFailure(NormalizationRun.failed(runId, source.sourceId(), requestKey, key,
                        registry.hash(), reason, RecordedInstant.now(clock)));
            } catch (RuntimeException e) {
                return report(NormalizationOutcome.UNRECORDED, reason, null, e.getClass().getSimpleName());
            }
            return report(NormalizationOutcome.FAILED, reason, null, errorType);
        }

        private NormalizationReport report(NormalizationOutcome outcome, NormalizationFailure failure,
                NormalizedDocument document, String errorType) {
            return new NormalizationReport(source.sourceId(), requestKey, key.contentHash(), key.parserId(),
                    key.parserVersion(), outcome, failure, document == null ? 0 : document.units().size(),
                    document == null ? Map.of() : document.countsByKind(),
                    Duration.between(started, clock.instant()), errorType);
        }
    }
}
