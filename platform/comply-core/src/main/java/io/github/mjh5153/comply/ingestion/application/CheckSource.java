package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

/**
 * One request of one source on one scheduled date (P2a spec §4, steps 3 to 6). Every path ends in exactly one
 * recorded outcome. A fetch, store or manifest failure becomes a FAILED row with its class, and so does any other
 * RuntimeException raised while fetching or storing: its row names only the exception class, never its message
 * (STORAGE_ERROR when it came from the store phase, otherwise UPSTREAM_ERROR). Only a failure to read the last
 * stored check or to record the outcome escapes as an exception (DEC-ACK).
 */
@Implements({"FR-02", "FR-03", "ING-04", "ING-12", "ING-16", "REL-08", "OBS-17", "OBS-18"})
public final class CheckSource {
    public static final String FETCHER_VERSION = "secure-fetcher/1";

    private final SourceFetcher fetcher;
    private final RawArtifactStore store;
    private final SourceCheckRepository checks;
    private final SourceMetadataReader metadata;
    private final Clock clock;
    private final ContentHash registryHash;

    public CheckSource(SourceFetcher fetcher, RawArtifactStore store, SourceCheckRepository checks,
            SourceMetadataReader metadata, Clock clock, ContentHash registryHash) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
        this.store = Objects.requireNonNull(store, "store");
        this.checks = Objects.requireNonNull(checks, "checks");
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.registryHash = Objects.requireNonNull(registryHash, "registryHash");
    }

    /** Empty when another run already recorded this request for this date (REL-01). */
    public Optional<CheckReport> check(SourceDefinition source, SourceRequest request, LocalDate scheduledDate) {
        Attempt attempt = new Attempt(source, request, scheduledDate, RecordedInstant.now(clock),
                checks.lastStored(source.sourceId(), request.key()));
        SourceCheck outcome = attempt.run();
        if (!checks.record(outcome)) {
            return Optional.empty();
        }
        CheckHistory history = checks.history(source.sourceId(), request.key());
        return Optional.of(new CheckReport(outcome, attempt.stats,
                history.staleAt(clock.instant(), source.freshnessPolicy()), history.consecutiveFailures()));
    }

    /** The mutable state of one check: the URI in flight and the fetch counters so far. */
    private final class Attempt {
        private final SourceDefinition source;
        private final SourceRequest request;
        private final LocalDate day;
        private final RecordedInstant startedAt;
        private final Optional<StoredCheck> last;
        private URI uri;
        private FetchStats stats = FetchStats.none();
        private int contentAttempts;
        private boolean storing;

        Attempt(SourceDefinition source, SourceRequest request, LocalDate day, RecordedInstant startedAt,
                Optional<StoredCheck> last) {
            this.source = source;
            this.request = request;
            this.day = day;
            this.startedAt = startedAt;
            this.last = last;
            this.uri = request.uri();
        }

        SourceCheck run() {
            try {
                if (request.kind() == RequestKind.ECFR_VERSIONED) {
                    return ecfr();
                }
                return fetchContent(null);
            } catch (FetchFailedException e) {
                stats = plus(stats, e.stats());
                return failed(e.failureClass(), e.getMessage(), e.httpStatus(), Math.max(1, e.stats().attempts()));
            } catch (ArtifactStoreException e) {
                return failed(FailureClass.STORAGE_ERROR, e.getMessage(), null, Math.max(1, contentAttempts));
            } catch (IOException e) {
                return failed(FailureClass.UPSTREAM_ERROR, "unreadable response: " + e.getClass().getSimpleName(),
                        null, Math.max(1, contentAttempts));
            } catch (RuntimeException e) {
                return failed(storing ? FailureClass.STORAGE_ERROR : FailureClass.UPSTREAM_ERROR,
                        e.getClass().getSimpleName(), null, Math.max(1, contentAttempts));
            }
        }

        /** FR-02: read the versions endpoint first; download the XML only for a newer amendment date. */
        private SourceCheck ecfr() throws FetchFailedException, ArtifactStoreException, IOException {
            SourcePublishedTime amendment;
            try (FetchResult versions = fetcher.fetch(FetchRequest.of(source, request.uri(), null, null))) {
                stats = plus(stats, versions.stats());
                if (versions.notModified()) {
                    return failed(FailureClass.UPSTREAM_ERROR, "versions endpoint answered 304 unasked", 304, 1);
                }
                amendment = metadata.ecfrLatestAmendment(versions.content());
            }
            if (!(amendment.value() instanceof KnownOrUnknown.Known<Instant> known)) {
                return failed(FailureClass.UPSTREAM_ERROR, "versions response states no amendment date", 200, 1);
            }
            if (last.isPresent() && last.get().sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> was
                    && !known.value().isAfter(was.value())) {
                StoredCheck stored = last.get();
                return SourceCheck.unchanged(source.sourceId(), request.key(), day, uri, stored.sha256(), null,
                        stored.etag(), stored.lastModified(), 0, registryHash, now(), amendment, startedAt, now());
            }
            uri = request.contentUri(LocalDate.ofInstant(known.value(), ZoneOffset.UTC));
            return fetchContent(amendment);
        }

        /** A conditional request (ING-16), then the hash decision (ING-12) and the two create-only writes (FR-03). */
        private SourceCheck fetchContent(SourcePublishedTime statedByVersions)
                throws FetchFailedException, ArtifactStoreException, IOException {
            String etag = last.map(StoredCheck::etag).orElse(null);
            String lastModified = last.map(StoredCheck::lastModified).orElse(null);
            try (FetchResult result = fetcher.fetch(FetchRequest.of(source, uri, etag, lastModified))) {
                stats = plus(stats, result.stats());
                contentAttempts = result.stats().attempts();
                RecordedInstant retrievedAt = now();
                if (result.notModified()) {
                    StoredCheck stored = last.orElse(null);
                    return SourceCheck.unchanged(source.sourceId(), request.key(), day, uri,
                            stored == null ? null : stored.sha256(), 304, result.etag(), result.lastModified(),
                            contentAttempts, registryHash, retrievedAt,
                            statedByVersions != null ? statedByVersions
                                    : stored == null ? SourcePublishedTime.unknown("not modified")
                                            : stored.sourceStatedAt(),
                            startedAt, now());
                }
                ContentHash sha256 = result.content().sha256();
                SourcePublishedTime stated = statedByVersions != null ? statedByVersions
                        : metadata.documentLastModified(result.content());
                if (last.isPresent() && last.get().sha256().equals(sha256)) {
                    return SourceCheck.unchanged(source.sourceId(), request.key(), day, uri, sha256, 200,
                            result.etag(), result.lastModified(), contentAttempts, registryHash, retrievedAt, stated,
                            startedAt, now());
                }
                ArtifactKey key = new ArtifactKey(source.authority(), source.sourceId(), sha256);
                storing = true;
                store.putArtifact(key, result.content());
                store.putManifest(key, RetrievalManifest.of(source.sourceId(), request.key(), uri, result,
                        retrievedAt, stated, registryHash, FETCHER_VERSION));
                return SourceCheck.changedStored(source.sourceId(), request.key(), day, uri, sha256,
                        result.content().bytes(), 200, result.etag(), result.lastModified(), contentAttempts,
                        registryHash, retrievedAt, stated, startedAt, now());
            }
        }

        private SourceCheck failed(FailureClass failureClass, String detail, Integer httpStatus, int attempts) {
            SourceId id = source.sourceId();
            RecordedInstant at = now();
            return SourceCheck.failed(id, request.key(), day, uri, failureClass, detail, httpStatus, attempts,
                    registryHash, at, startedAt, at);
        }
    }

    private RecordedInstant now() {
        return RecordedInstant.now(clock);
    }

    private static FetchStats plus(FetchStats a, FetchStats b) {
        return new FetchStats(a.attempts() + b.attempts(), a.retries() + b.retries(),
                a.rateLimitedWaits() + b.rateLimitedWaits(), a.compressedBytes() + b.compressedBytes(),
                a.duration().plus(b.duration()));
    }
}
