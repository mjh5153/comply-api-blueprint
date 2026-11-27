package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.UnitCheck;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"DATA-18", "DATA-11", "FR-07", "NORM-16", "DATA-34"})
class JdbcReviewRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    final DataSource api = DB.loginAs("api_rw").dataSource();
    final JdbcReviewRepository repository = new JdbcReviewRepository(api, new NetworkntCanonicalValidator());

    static ReviewDecision decision(UUID draft, ReviewAction action, ReviewOutcome outcome, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), draft, action, outcome, "reviewer-it", action.requiredRole(),
                new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z")), null, findings, null);
    }

    @Test
    @Tag("FR-07")
    @Tag("NORM-16")
    void FR07_NORM16_aSnapshotCarriesTheRunAndAPerUnitSchemaResult() {
        ReviewSeeds.Seeded good = SEEDS.nistDraft();
        ReviewSeeds.Seeded bad = SEEDS.nistDraftWithInvalidUnit();

        DraftSnapshot snapshot = repository.snapshot(good.draftId()).orElseThrow();
        assertThat(snapshot.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(snapshot.run().runId()).isEqualTo(good.runId());
        assertThat(snapshot.runSucceeded()).isTrue();
        assertThat(snapshot.recordedUnitCount()).isEqualTo(2);
        assertThat(snapshot.units()).extracting(UnitCheck::locator, UnitCheck::schemaValid)
                .containsExactly(tuple("nist:ac-1", true), tuple("nist:catalog", true));
        assertThat(repository.snapshot(bad.draftId()).orElseThrow().units()).extracting(UnitCheck::schemaValid)
                .containsExactly(false, true);
        assertThat(repository.snapshot(UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("DATA-34")
    void DATA34_theSnapshotCarriesAPrecomputedCheckPerProposal() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        DraftSnapshot snapshot = repository.snapshot(staged.draftId()).orElseThrow();
        assertThat(snapshot.proposals()).singleElement().satisfies(p -> {
            assertThat(p.proposalId()).isEqualTo(staged.proposalId());
            assertThat(p.status()).isEqualTo(ProposalStatus.AI_PROPOSED);
            // the seeded body is not a full rule-proposal/1 document, so its predicate is invalid
            assertThat(p.predicateValid()).isFalse();
        });
    }

    @Test
    @Tag("DATA-18")
    @Tag("DATA-11")
    void DATA18_DATA11_decisionsAreStoredInsertOnly() {
        UUID draft = SEEDS.nistDraft().draftId();

        assertThat(repository.decide(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, List.of()), 1,
                DraftState.DRAFT_PARSED, DraftState.VALIDATED)).isFalse();
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_PARSED");
        assertThat(repository.decide(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, List.of()), 0,
                DraftState.DRAFT_PARSED, DraftState.VALIDATED)).isTrue();
        repository.record(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.FAILED, List.of(FindingCode.LOCATOR_MISSING)));
        assertThat(SEEDS.state(draft)).isEqualTo("VALIDATED");

        List<Map<String, Object>> rows = DB.admin().sql("""
                select action, outcome, subject_ref, role, array_to_string(findings, ',') as findings
                from comply.review_decision where draft_id = :d order by outcome desc""")
                .param("d", draft).query().listOfRows();
        assertThat(rows).extracting(r -> r.get("outcome") + ":" + r.get("findings"))
                .containsExactly("SUCCEEDED:", "FAILED:LOCATOR_MISSING");
        assertThat(rows).allSatisfy(r -> assertThat(r.get("role")).isEqualTo("CATALOG_REVIEWER"));

        JdbcClient asApi = JdbcClient.create(api);
        assertThatThrownBy(() -> asApi.sql("update comply.review_decision set outcome = 'FAILED' where draft_id = :d")
                .param("d", draft).update()).isInstanceOf(DataAccessException.class);
        for (String dml : List.of("update comply.review_decision set subject_ref = 'x' where draft_id = :d",
                "delete from comply.review_decision where draft_id = :d")) {
            assertThatThrownBy(() -> DB.admin().sql(dml).param("d", draft).update())
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
        }
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.review_decision").update())
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
    }
}
