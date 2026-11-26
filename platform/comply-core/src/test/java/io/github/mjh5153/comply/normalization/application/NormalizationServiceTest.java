package io.github.mjh5153.comply.normalization.application;

import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.CLOCK;
import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.UNSTATED;
import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.ecfr;
import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.nist;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.Locks;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.ObjectStore;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.Repository;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.StoredChecks;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.TextParser;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.TwoUnitBuilder;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.Validator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizationStatus;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-02", "NORM-10", "FR-05", "ING-14", "REL-07", "INV-11", "INV-12"})
class NormalizationServiceTest {
    final StoredChecks checks = new StoredChecks();
    final ObjectStore store = new ObjectStore();
    final Locks lock = new Locks();
    final TextParser oscal = new TextParser(ParserId.OSCAL_CATALOG_JSON);
    final TextParser xml = new TextParser(ParserId.ECFR_FULL_XML);
    final TwoUnitBuilder nistBuilder = new TwoUnitBuilder(ParserId.OSCAL_CATALOG_JSON, UnitKind.CONTROL);
    final TwoUnitBuilder hipaaBuilder = new TwoUnitBuilder(ParserId.ECFR_FULL_XML, UnitKind.REQUIREMENT);
    final Validator validator = new Validator();
    final Repository repository = new Repository();
    final List<NormalizationReport> observed = new ArrayList<>();

    NormalizationService service(SourceDefinition... sources) {
        return new NormalizationService(SourceRegistry.of(List.of(sources)), checks, store, lock,
                List.of(oscal, xml), List.of(nistBuilder, hipaaBuilder), validator, repository,
                (source, requestKey, work) -> {
                    NormalizationReport report = work.get();
                    observed.add(report);
                    return report;
                }, CLOCK);
    }

    ContentHash stored(SourceDefinition source, String requestKey, String content, SourcePublishedTime statedAt) {
        ContentHash hash = store.put(source, content);
        checks.put(source.sourceId(), requestKey, new StoredCheck(hash, null, null, statedAt));
        return hash;
    }

    @Test
    @Tag("AGT-02")
    void AGT02_aStoredArtifactIsParsedBuiltValidatedAndRecordedWithADraftParsedDraft() {
        ContentHash hash = stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        SourceRegistry registry = SourceRegistry.of(List.of(nist()));

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.SUCCEEDED);
        NormalizationReport report = result.reports().get(0);
        assertThat(report.contentHash()).isEqualTo(hash);
        assertThat(report.parserId()).isEqualTo(ParserId.OSCAL_CATALOG_JSON);
        assertThat(report.unitCount()).isEqualTo(2);
        assertThat(report.unitsByKind()).isEqualTo(Map.of(UnitKind.CONTROL, 2));
        assertThat(report.failure()).isNull();
        assertThat(oscal.parsed).containsExactly("{\"catalog\":1}");
        assertThat(validator.validated).containsExactly(ParserId.OSCAL_CATALOG_JSON);
        NormalizationRun run = repository.runs.get(0);
        assertThat(run.status()).isEqualTo(NormalizationStatus.SUCCEEDED);
        assertThat(run.key()).isEqualTo(ReuseKey.current(hash, ParserId.OSCAL_CATALOG_JSON));
        assertThat(run.registryHash()).isEqualTo(registry.hash());
        assertThat(run.unitCount()).isEqualTo(2);
        assertThat(repository.units.get(run.runId())).hasSize(2);
        CatalogDraft draft = repository.draftFor(run.runId()).orElseThrow();
        assertThat(draft.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(draft.state().canMoveTo(DraftState.VALIDATED)).isTrue();
        assertThat(observed).containsExactlyElementsOf(result.reports());
        assertThat(lock.held).as("the lock is released").isEmpty();
    }

    @Test
    @Tag("NORM-10")
    void NORM10_theEcfrRunCarriesTheAmendmentDateAsEffectiveTimeAndTheEditionNote() {
        SourcePublishedTime amended = SourcePublishedTime.known(Instant.parse("2026-11-19T00:00:00Z"));
        stored(ecfr(), "part-164", "<part/>", amended);
        hipaaBuilder.effective = SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z"));
        hipaaBuilder.editionNote = NormalizedDocument.ECFR_EDITION_NOTE;

        service(ecfr()).run();

        assertThat(hipaaBuilder.contexts)
                .containsExactly(new BuildContext(ecfr().sourceId(), "part-164", amended));
        NormalizationRun run = repository.runs.get(0);
        assertThat(run.sourceEffective()).isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(run.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(run.editionNote()).isEqualTo("eCFR editorial compilation; not the official legal edition");
    }

    @Test
    @Tag("FR-05")
    void FR05_anInvalidDocumentRecordsOnlyAFailedRunAndNoUnitsOrDraft() {
        stored(nist(), "catalog", "{}", UNSTATED);
        validator.failFor.put(ParserId.OSCAL_CATALOG_JSON, NormalizationFailure.UNIT_INVALID);

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome, NormalizationReport::failure,
                NormalizationReport::unitCount)
                .containsExactly(tuple(NormalizationOutcome.FAILED, NormalizationFailure.UNIT_INVALID, 0));
        assertThat(repository.runs).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(NormalizationStatus.FAILED);
            assertThat(run.failureReason()).isEqualTo(NormalizationFailure.UNIT_INVALID);
            assertThat(run.unitCount()).isZero();
        });
        assertThat(repository.units).isEmpty();
        assertThat(repository.drafts).isEmpty();
    }

    @Test
    @Tag("ING-14")
    @Tag("REL-07")
    @Tag("INV-11")
    void ING14_REL07_INV11_unchangedContentIsReusedAndNeitherParsedNorWrittenAgain() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        NormalizationService service = service(nist());
        service.run();

        NormalizationService.Result second = service.run();

        assertThat(second.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.REUSED);
        assertThat(second.reports().get(0).unitCount()).isZero();
        assertThat(oscal.parsed).hasSize(1);
        assertThat(repository.runs).hasSize(1);
        assertThat(repository.drafts).hasSize(1);
    }

    @Test
    @Tag("INV-11")
    void INV11_aKeyRecordedByAnotherExecutionFirstIsReportedReusedAndNothingIsWritten() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        repository.anotherExecutionWins = true;

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.REUSED);
        assertThat(repository.runs).isEmpty();
        assertThat(repository.drafts).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_eachEnabledSourcesLatestStoredArtifactIsNormalizedAndRequestsWithoutOneAreSkipped() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);

        NormalizationService.Result result = service(nist(), ecfr()).run();

        assertThat(result.reports()).extracting(r -> r.sourceId().value() + "/" + r.requestKey(),
                NormalizationReport::outcome)
                .containsExactly(tuple("ecfr-title45-hipaa/part-164", NormalizationOutcome.SUCCEEDED),
                        tuple("nist-sp-800-53-r5-oscal/catalog", NormalizationOutcome.SUCCEEDED));
        assertThat(xml.parsed).containsExactly("<part n=\"164\"/>");
        assertThat(result.unread()).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_eachFailureRecordsItsFixedReasonAndTheNextArtifactStillRuns() {
        checks.put(nist().sourceId(), "catalog", new StoredCheck(
                ContentHash.of("never stored".getBytes(java.nio.charset.StandardCharsets.UTF_8)), null, null,
                UNSTATED));
        stored(ecfr(), "part-162", "<part n=\"162\"/>", UNSTATED);
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);
        hipaaBuilder.throwWith = new IllegalStateException("remote text that must never be logged");

        NormalizationService.Result result = service(nist(), ecfr()).run();

        assertThat(result.reports()).extracting(NormalizationReport::requestKey, NormalizationReport::outcome,
                NormalizationReport::failure, NormalizationReport::errorType)
                .containsExactly(
                        tuple("part-162", NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR,
                                "IllegalStateException"),
                        tuple("part-164", NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR,
                                "IllegalStateException"),
                        tuple("catalog", NormalizationOutcome.FAILED, NormalizationFailure.ARTIFACT_UNREADABLE,
                                null));
        assertThat(repository.runs).extracting(NormalizationRun::failureReason)
                .containsExactly(NormalizationFailure.INTERNAL_ERROR, NormalizationFailure.INTERNAL_ERROR,
                        NormalizationFailure.ARTIFACT_UNREADABLE);
        assertThat(repository.drafts).isEmpty();
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_aStackOverflowErrorFromAParserIsRecordedAsOneFailedRunAndTheNextArtifactStillRuns() {
        stored(ecfr(), "part-162", "<part n=\"162\"/>", UNSTATED);
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);
        xml.errorOnce = new StackOverflowError("remote text that must never be logged");

        NormalizationService.Result result = service(ecfr()).run();

        assertThat(result.reports()).extracting(NormalizationReport::requestKey, NormalizationReport::outcome,
                NormalizationReport::failure, NormalizationReport::errorType)
                .containsExactly(
                        tuple("part-162", NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR,
                                "StackOverflowError"),
                        tuple("part-164", NormalizationOutcome.SUCCEEDED, null, null));
        assertThat(repository.runs).extracting(NormalizationRun::failureReason)
                .containsExactly(NormalizationFailure.INTERNAL_ERROR, null);
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_aRuntimeExceptionFromRecordSuccessIsRecordedAsOneFailedRunWithTheSameRunId() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        repository.failSuccesses = new IllegalStateException("database unavailable");
        List<NormalizationRun> attempted = new ArrayList<>();
        NormalizationRepository spy = new NormalizationRepository() {
            @Override
            public boolean hasSucceeded(ReuseKey key) {
                return repository.hasSucceeded(key);
            }

            @Override
            public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
                attempted.add(run);
                return repository.recordSuccess(run, document);
            }

            @Override
            public void recordFailure(NormalizationRun run) {
                repository.recordFailure(run);
            }

            @Override
            public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
                return repository.advanceDraft(draftId, expectedVersion, from, to);
            }

            @Override
            public Optional<CatalogDraft> draftFor(UUID runId) {
                return repository.draftFor(runId);
            }
        };
        NormalizationService service = new NormalizationService(SourceRegistry.of(List.of(nist())), checks, store,
                lock, List.of(oscal, xml), List.of(nistBuilder, hipaaBuilder), validator, spy,
                (source, requestKey, work) -> work.get(), CLOCK);

        NormalizationService.Result result = service.run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome, NormalizationReport::failure,
                NormalizationReport::errorType)
                .containsExactly(tuple(NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR,
                        "IllegalStateException"));
        assertThat(attempted).hasSize(1);
        assertThat(repository.runs).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(NormalizationStatus.FAILED);
            assertThat(run.failureReason()).isEqualTo(NormalizationFailure.INTERNAL_ERROR);
            assertThat(run.runId()).isEqualTo(attempted.get(0).runId());
        });
        assertThat(repository.units).isEmpty();
        assertThat(repository.drafts).isEmpty();
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_aFailureThatCannotBeRecordedIsReportedUnrecordedAndLaterArtifactsStillRun() {
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);
        stored(nist(), "catalog", "{}", UNSTATED);
        validator.failFor.put(ParserId.ECFR_FULL_XML, NormalizationFailure.UNIT_INVALID);
        repository.failFailures = new IllegalStateException("database unavailable");

        NormalizationService.Result result = service(nist(), ecfr()).run();

        assertThat(result.reports()).extracting(NormalizationReport::requestKey, NormalizationReport::outcome,
                NormalizationReport::failure, NormalizationReport::errorType)
                .containsExactly(
                        tuple("part-164", NormalizationOutcome.UNRECORDED, NormalizationFailure.UNIT_INVALID,
                                "IllegalStateException"),
                        tuple("catalog", NormalizationOutcome.SUCCEEDED, null, null));
        assertThat(repository.runs).extracting(NormalizationRun::status)
                .containsExactly(NormalizationStatus.SUCCEEDED);

        checks.failReads = new IllegalStateException("database unavailable");
        NormalizationService.Result unread = service(nist()).run();

        assertThat(unread.reports()).isEmpty();
        assertThat(unread.unread()).containsExactly(
                new NormalizationService.Unread(nist().sourceId(), "catalog", "IllegalStateException"));
    }

    @Test
    @Tag("REL-07")
    void REL07_anArtifactLockedByAnotherExecutionIsSkippedAndNothingIsWritten() {
        ContentHash hash = stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        lock.heldElsewhere.add(ReuseKey.current(hash, ParserId.OSCAL_CATALOG_JSON).lockKey());

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.LOCKED_ELSEWHERE);
        assertThat(oscal.parsed).isEmpty();
        assertThat(repository.runs).isEmpty();
    }

    @Test
    @Tag("REL-07")
    void REL07_aFailedArtifactIsRetriedOnTheNextRunAndTheFailedRowStays() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        validator.failFor.put(ParserId.OSCAL_CATALOG_JSON, NormalizationFailure.UNIT_INVALID);
        NormalizationService service = service(nist());
        service.run();
        validator.failFor.clear();

        NormalizationService.Result retry = service.run();

        assertThat(retry.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.SUCCEEDED);
        assertThat(repository.runs).extracting(NormalizationRun::status)
                .containsExactly(NormalizationStatus.FAILED, NormalizationStatus.SUCCEEDED);
        assertThat(repository.runs.get(0).runId()).isNotEqualTo(repository.runs.get(1).runId());
    }

    @Test
    @Tag("INV-12")
    void INV12_newContentWritesANewRunAndLeavesTheEarlierRunAndDraftUntouched() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        NormalizationService service = service(nist());
        service.run();
        NormalizationRun firstRun = repository.runs.get(0);
        CatalogDraft firstDraft = repository.drafts.get(0);
        ContentHash newer = stored(nist(), "catalog", "{\"catalog\":2}", UNSTATED);

        NormalizationService.Result result = service.run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome, NormalizationReport::contentHash)
                .containsExactly(tuple(NormalizationOutcome.SUCCEEDED, newer));
        assertThat(repository.runs).hasSize(2);
        assertThat(repository.runs.get(0)).isEqualTo(firstRun);
        assertThat(repository.drafts).hasSize(2);
        assertThat(repository.drafts.get(0)).isEqualTo(firstDraft);
        assertThat(repository.runs.get(1).key().contentHash()).isEqualTo(newer);
    }
}
