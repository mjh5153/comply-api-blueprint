package io.github.mjh5153.comply.normalization.application;

import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.License;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizationStatus;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** In-memory ports for NormalizationServiceTest. The JDBC and GCS adapters are verified in their own ITs. */
final class NormalizationFakes {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-23T08:00:00Z"), ZoneOffset.UTC);
    static final SourcePublishedTime UNSTATED = SourcePublishedTime.unknown("not stated in the test");

    private NormalizationFakes() {
    }

    static SourceDefinition nist() {
        return new SourceDefinition(SourceId.of("nist-sp-800-53-r5-oscal"), "nist", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "oscal-catalog-json", 6,
                List.of("application/json", "text/plain"),
                new AllowRule("raw.githubusercontent.com", 443, "/usnistgov/oscal-content/v1.6.0/", List.of()),
                List.of(new SourceRequest("catalog", RequestKind.DIRECT, URI.create(
                        "https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/"
                                + "json/NIST_SP-800-53_rev5_catalog.json"), null)));
    }

    /** The eCFR source with two parts, so one part can be missing or fail while the other still runs. */
    static SourceDefinition ecfr() {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"),
                new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=162", "part=164")),
                List.of(part("162"), part("164")));
    }

    private static SourceRequest part(String part) {
        return new SourceRequest("part-" + part, RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=" + part),
                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=" + part);
    }

    /** Only {@code lastStored} is used by the service. */
    static final class StoredChecks implements SourceCheckRepository {
        final Map<String, StoredCheck> latest = new HashMap<>();
        RuntimeException failReads;

        void put(SourceId sourceId, String requestKey, StoredCheck check) {
            latest.put(sourceId.value() + "/" + requestKey, check);
        }

        @Override
        public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
            if (failReads != null) {
                throw failReads;
            }
            return Optional.ofNullable(latest.get(sourceId.value() + "/" + requestKey));
        }

        @Override
        public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean record(SourceCheck check) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CheckHistory history(SourceId sourceId, String requestKey) {
            throw new UnsupportedOperationException();
        }
    }

    /** Read-only store; {@code open} is the interface default over {@code read}. */
    static final class ObjectStore implements RawArtifactStore {
        final Map<String, byte[]> objects = new HashMap<>();

        ContentHash put(SourceDefinition source, String content) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            ContentHash hash = ContentHash.of(bytes);
            objects.put(new ArtifactKey(source.authority(), source.sourceId(), hash).artifactName(), bytes);
            return hash;
        }

        @Override
        public Optional<byte[]> read(String objectName) {
            return Optional.ofNullable(objects.get(objectName)).map(byte[]::clone);
        }

        @Override
        public StoreWrite putArtifact(ArtifactKey key, StagedContent content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) {
            throw new UnsupportedOperationException();
        }
    }

    static final class Locks implements SourceLock {
        final Set<LockKey> heldElsewhere = new HashSet<>();
        final Set<LockKey> held = new HashSet<>();

        @Override
        public Optional<Held> tryLock(LockKey key) {
            if (heldElsewhere.contains(key) || !held.add(key)) {
                return Optional.empty();
            }
            return Optional.of(() -> held.remove(key));
        }
    }

    /** Reads the whole stream as text; the tree is that text. */
    static final class TextParser implements ArtifactParser {
        final ParserId id;
        final List<String> parsed = new ArrayList<>();
        /** When set, the next parse throws it once, then the parser works again. */
        Error errorOnce;

        TextParser(ParserId id) {
            this.id = id;
        }

        @Override
        public ParserId id() {
            return id;
        }

        @Override
        public ParsedSource parse(InputStream in) {
            if (errorOnce != null) {
                Error error = errorOnce;
                errorOnce = null;
                throw error;
            }
            try {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                parsed.add(text);
                return new ParsedSource.JsonDocument(text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Two units: a root and one child. Can be made to throw. */
    static final class TwoUnitBuilder implements DocumentBuilder {
        final ParserId id;
        final UnitKind kind;
        final List<BuildContext> contexts = new ArrayList<>();
        SourceEffectiveTime effective = SourceEffectiveTime.unknown("not stated in the test");
        String editionNote;
        RuntimeException throwWith;

        TwoUnitBuilder(ParserId id, UnitKind kind) {
            this.id = id;
            this.kind = kind;
        }

        @Override
        public ParserId id() {
            return id;
        }

        @Override
        public NormalizedDocument build(ParsedSource source, BuildContext context) {
            contexts.add(context);
            if (throwWith != null) {
                throw throwWith;
            }
            String text = (String) ((ParsedSource.JsonDocument) source).root();
            List<NormalizedUnit> units = List.of(
                    new NormalizedUnit("t:root", null, 1, kind, Map.of("text", text)),
                    new NormalizedUnit("t:root/1", "t:root", 1, kind, Map.of("text", "child")));
            return new NormalizedDocument(units, UNSTATED, effective, editionNote);
        }
    }

    static final class Validator implements CanonicalValidator {
        final List<ParserId> validated = new ArrayList<>();
        final Map<ParserId, NormalizationFailure> failFor = new HashMap<>();

        @Override
        public void validate(ParserId parser, NormalizedDocument document) throws NormalizationException {
            validated.add(parser);
            if (failFor.containsKey(parser)) {
                throw new NormalizationException(failFor.get(parser));
            }
        }
    }

    /** Insert-only, like the JDBC repository: nothing is ever replaced or removed. */
    static final class Repository implements NormalizationRepository {
        final List<NormalizationRun> runs = new ArrayList<>();
        final Map<UUID, List<NormalizedUnit>> units = new LinkedHashMap<>();
        final List<CatalogDraft> drafts = new ArrayList<>();
        RuntimeException failFailures;
        RuntimeException failSuccesses;
        boolean anotherExecutionWins;

        @Override
        public boolean hasSucceeded(ReuseKey key) {
            return runs.stream().anyMatch(r -> r.status() == NormalizationStatus.SUCCEEDED && r.key().equals(key));
        }

        @Override
        public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
            if (failSuccesses != null) {
                throw failSuccesses;
            }
            if (anotherExecutionWins || hasSucceeded(run.key())) {
                return Optional.empty();
            }
            runs.add(run);
            units.put(run.runId(), document.units());
            CatalogDraft draft = new CatalogDraft(UUID.randomUUID(), run.runId(), DraftState.DRAFT_PARSED, 0,
                    run.processedAt());
            drafts.add(draft);
            return Optional.of(draft);
        }

        @Override
        public void recordFailure(NormalizationRun run) {
            if (failFailures != null) {
                throw failFailures;
            }
            runs.add(run);
        }

        @Override
        public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
            throw new UnsupportedOperationException("the service never advances a draft in P2b");
        }

        @Override
        public Optional<CatalogDraft> draftFor(UUID runId) {
            return drafts.stream().filter(d -> d.runId().equals(runId)).findFirst();
        }
    }
}
