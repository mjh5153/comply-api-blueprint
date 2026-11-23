package io.github.mjh5153.comply.ingestion.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-02", "FR-03", "ING-04", "ING-12", "ING-16", "REL-08", "OBS-17", "OBS-18"})
class CheckSourceTest {
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-22T08:00:00Z"), ZoneOffset.UTC);

    final FakeFetcher fetcher = new FakeFetcher();
    final FakeStore store = new FakeStore();
    final InMemorySourceChecks checks = new InMemorySourceChecks();
    final FakeMetadata metadata = new FakeMetadata();
    final CheckSource checkSource = new CheckSource(fetcher, store, checks, metadata, CLOCK, Sources.REGISTRY);

    CheckReport check(SourceDefinition source, LocalDate day) {
        return checkSource.check(source, source.requests().get(0), day).orElseThrow();
    }

    static ContentHash sha(String body) {
        return ContentHash.of(body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @Tag("FR-03")
    void FR03_newContentIsStoredAsArtifactThenManifestAndRecordedAsChangedStored() {
        metadata.documentStatedAt = SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z"));
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");

        CheckReport report = check(Sources.nist(), DAY);

        SourceCheck row = report.check();
        assertThat(row.outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(row.sha256()).isEqualTo(sha("{\"catalog\":{}}"));
        assertThat(row.httpStatus()).isEqualTo(200);
        assertThat(row.etag()).isEqualTo("\"n1\"");
        assertThat(row.requestUri()).isEqualTo(Sources.NIST_URI);
        assertThat(row.registryHash()).isEqualTo(Sources.REGISTRY);
        assertThat(row.sourceStatedAt()).isEqualTo(metadata.documentStatedAt);
        ArtifactKey key = new ArtifactKey("nist", Sources.nist().sourceId(), row.sha256());
        assertThat(store.objects.keySet()).containsExactly(key.artifactName(), key.manifestName());
        RetrievalManifest manifest = (RetrievalManifest) store.objects.get(key.manifestName());
        assertThat(manifest.fetcherVersion()).isEqualTo(CheckSource.FETCHER_VERSION);
        assertThat(manifest.requestKey()).isEqualTo("catalog");
        assertThat(fetcher.served).allSatisfy(content -> assertThat(content.closed).isTrue());
        assertThat(checks.rows).containsExactly(row);
    }

    @Test
    @Tag("ING-16")
    void ING16_theNextRequestCarriesTheStoredValidatorsAndA304IsUnchangedWithoutAStoreWrite() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        check(Sources.nist(), DAY.minusDays(1));
        store.objects.clear();
        fetcher.notModified(Sources.NIST_URI);

        CheckReport report = check(Sources.nist(), DAY);

        assertThat(fetcher.requests.get(1).etag()).isEqualTo("\"n1\"");
        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(report.check().httpStatus()).isEqualTo(304);
        assertThat(report.check().sha256()).isEqualTo(sha("{\"catalog\":{}}"));
        assertThat(store.objects).isEmpty();
    }

    @Test
    @Tag("ING-12")
    void ING12_aFullResponseWithTheLastStoredHashIsUnchangedAndWritesNothing() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        check(Sources.nist(), DAY.minusDays(1));
        store.objects.clear();
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n2\"");

        CheckReport report = check(Sources.nist(), DAY);

        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(report.check().httpStatus()).isEqualTo(200);
        assertThat(store.objects).isEmpty();
        assertThat(fetcher.served).allSatisfy(content -> assertThat(content.closed).isTrue());
    }

    @Test
    @Tag("FR-02")
    void FR02_anEcfrPartWhoseAmendmentDateIsNotNewerIsUnchangedWithoutDownloadingTheXml() {
        fetcher.ok(Sources.VERSIONS_164, "2026-10-01", "application/json", null)
                .ok(Sources.full164("2026-10-01"), "<part n=\"164\"/>", "application/xml", "\"e1\"");
        CheckReport first = check(Sources.ecfr(), DAY.minusDays(1));
        assertThat(first.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(first.check().requestUri()).isEqualTo(Sources.full164("2026-10-01"));
        assertThat(first.check().sourceStatedAt())
                .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z")));
        int requestsBefore = fetcher.requests.size();

        CheckReport second = check(Sources.ecfr(), DAY);

        assertThat(second.check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(second.check().attempts()).as("no content request").isZero();
        assertThat(fetcher.requests.subList(requestsBefore, fetcher.requests.size()))
                .extracting(r -> r.uri()).containsExactly(Sources.VERSIONS_164);
        assertThat(second.stats().attempts()).as("the versions request is still counted").isEqualTo(1);

        fetcher.ok(Sources.VERSIONS_164, "2026-11-20", "application/json", null)
                .ok(Sources.full164("2026-11-20"), "<part n=\"164\" v=\"2\"/>", "application/xml", "\"e2\"");
        CheckReport third = check(Sources.ecfr(), DAY.plusDays(1));
        assertThat(third.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(third.check().requestUri()).isEqualTo(Sources.full164("2026-11-20"));
    }

    @Test
    @Tag("FR-02")
    void FR02_aVersionsResponseWithoutAnAmendmentDateFailsAsAnUpstreamError() {
        fetcher.ok(Sources.VERSIONS_164, "none", "application/json", null);

        CheckReport report = check(Sources.ecfr(), DAY);

        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(report.check().failureClass()).isEqualTo(FailureClass.UPSTREAM_ERROR);
        assertThat(report.check().requestUri()).isEqualTo(Sources.VERSIONS_164);
    }

    @Test
    @Tag("REL-08")
    void REL08_aFailedManifestWriteIsAStorageErrorAndTheNextRunCompletesThePair() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        store.failManifestWrites = true;

        CheckReport failed = check(Sources.nist(), DAY.minusDays(1));

        assertThat(failed.check().outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(failed.check().failureClass()).isEqualTo(FailureClass.STORAGE_ERROR);
        assertThat(store.objects.keySet()).singleElement().asString().endsWith("/artifact");

        store.failManifestWrites = false;
        CheckReport next = check(Sources.nist(), DAY);

        assertThat(next.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(store.objects.keySet()).hasSize(2).anySatisfy(name -> assertThat(name).endsWith("/manifest.json"));
    }

    @Test
    @Tag("ING-04")
    void ING04_aSecondCheckOfTheSameRequestAndDayRecordsNothingAndReportsNothing() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        check(Sources.nist(), DAY);

        assertThat(checkSource.check(Sources.nist(), Sources.nist().requests().get(0), DAY)).isEmpty();
        assertThat(checks.rows).hasSize(1);
    }

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_fetchFailuresAreRecordedWithTheirClassAndRaiseTheStreakAndStaleness() {
        fetcher.fails(Sources.NIST_URI, FailureClass.TRANSIENT, 503);

        CheckReport first = check(Sources.nist(), DAY.minusDays(2));
        CheckReport second = check(Sources.nist(), DAY.minusDays(1));

        assertThat(first.check().failureClass()).isEqualTo(FailureClass.TRANSIENT);
        assertThat(first.check().httpStatus()).isEqualTo(503);
        assertThat(first.check().attempts()).isEqualTo(3);
        assertThat(first.stats().retries()).isEqualTo(2);
        assertThat(first.consecutiveFailures()).isEqualTo(1);
        assertThat(second.consecutiveFailures()).isEqualTo(2);
        assertThat(second.stale()).as("never succeeded").isTrue();

        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", null);
        CheckReport recovered = check(Sources.nist(), DAY);
        assertThat(recovered.consecutiveFailures()).isZero();
        assertThat(recovered.stale()).isFalse();
    }

    @Test
    @Tag("ING-16")
    void ING16_aValidatorOverFiveHundredTwelveOrNotPrintableAsciiIsRecordedAsNullAndNeverSentBack() {
        String longEtag = "\"" + "a".repeat(512) + "\"";
        fetcher.okWithValidators(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", longEtag,
                "Fri, 20 Nov 2026 00:00:00\u0007 GMT");

        SourceCheck first = check(Sources.nist(), DAY.minusDays(1)).check();

        assertThat(first.outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(first.etag()).isNull();
        assertThat(first.lastModified()).isNull();

        fetcher.okWithValidators(Sources.NIST_URI, "{\"catalog\":{\"v\":2}}", "text/plain", "caf\u00e9", null);
        SourceCheck second = check(Sources.nist(), DAY).check();

        assertThat(second.outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(second.etag()).isNull();
        assertThat(fetcher.requests.get(1).etag()).isNull();
        assertThat(fetcher.requests.get(1).lastModified()).isNull();
    }

    @Test
    @Tag("ING-16")
    void ING16_aPreviouslyStoredBadValidatorIsNotSentOnTheNextRequest() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", null);
        InMemorySourceChecks stored = new InMemorySourceChecks() {
            @Override
            public java.util.Optional<io.github.mjh5153.comply.ingestion.domain.StoredCheck> lastStored(
                    io.github.mjh5153.comply.shared.domain.SourceId sourceId, String requestKey) {
                return java.util.Optional.of(new io.github.mjh5153.comply.ingestion.domain.StoredCheck(
                        sha("older"), "\"caf\ufffd\"", "bad\u0001date", SourcePublishedTime.unknown("none")));
            }
        };
        CheckSource source = new CheckSource(fetcher, store, stored, metadata, CLOCK, Sources.REGISTRY);

        CheckReport report = source.check(Sources.nist(), Sources.nist().requests().get(0), DAY).orElseThrow();

        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(fetcher.requests).singleElement().satisfies(request -> {
            assertThat(request.etag()).isNull();
            assertThat(request.lastModified()).isNull();
        });
    }

    @Test
    @Tag("OBS-17")
    void OBS17_aRuntimeExceptionFromTheFetcherIsRecordedAsAnUpstreamErrorNamingOnlyTheClass() {
        fetcher.throwsRuntime(Sources.NIST_URI, new IllegalArgumentException("secret https://evil.example/x"));

        SourceCheck row = check(Sources.nist(), DAY).check();

        assertThat(row.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(row.failureClass()).isEqualTo(FailureClass.UPSTREAM_ERROR);
        assertThat(row.failureDetail()).isEqualTo("IllegalArgumentException");
        assertThat(checks.rows).containsExactly(row);
    }

    @Test
    @Tag("REL-08")
    void REL08_aRuntimeExceptionFromTheStoreIsRecordedAsAStorageErrorNamingOnlyTheClass() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        store.failArtifactWritesWith = new IllegalStateException("bucket secret-bucket exploded");

        SourceCheck row = check(Sources.nist(), DAY).check();

        assertThat(row.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(row.failureClass()).isEqualTo(FailureClass.STORAGE_ERROR);
        assertThat(row.failureDetail()).isEqualTo("IllegalStateException");
        assertThat(fetcher.served).allSatisfy(content -> assertThat(content.closed).isTrue());
    }
}
