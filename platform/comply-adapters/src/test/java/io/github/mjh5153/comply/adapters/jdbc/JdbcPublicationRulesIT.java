package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.inference.domain.Confidence;
import io.github.mjh5153.comply.inference.domain.ConfidenceLevel;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.PlannedRule;
import io.github.mjh5153.comply.review.domain.RuleOrigin;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Publication reads the accepted proposals and copies them into catalog_rule on the publisher pool (decision 5). */
@Implements({"AC-05", "DATA-34"})
class JdbcPublicationRulesIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String PREDICATE_FACT = "nist.system_in_scope";
    final DataSource publisher = DB.loginAs("publisher").dataSource();

    static String body() {
        return new JacksonStageCodec().encodeProposal(new RuleProposal("nist:ac-1",
                new Predicate.FactEquals(PREDICATE_FACT, true), List.of(PREDICATE_FACT), List.of(),
                new Confidence(ConfidenceLevel.HIGH, ConfidenceLevel.MEDIUM), List.of("nist:ac-1", "nist:catalog"),
                RuleProposal.OPERATION));
    }

    @Test
    @Tag("AC-05")
    @Tag("DATA-34")
    void AC05_DATA34_publicationCountsUndecidedProposalsAndCopiesAcceptedOnesIntoCatalogRule() {
        AgentSeeds.Staged undecided = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", body());
        AgentSeeds.Staged accepted = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", body());
        AgentSeeds.acceptProposal(DB, accepted);
        PublisherRuleGuardsIT.Ids ids = PublisherRuleGuardsIT.Ids.next();
        AtomicReference<Integer> undecidedCount = new AtomicReference<>();
        AtomicReference<Integer> acceptedUndecidedCount = new AtomicReference<>();
        AtomicReference<List<AcceptedRule>> read = new AtomicReference<>();
        UUID draftRun = DB.admin().sql("select run_id from comply.catalog_draft where draft_id = :d")
                .param("d", accepted.draftId()).query(UUID.class).single();

        new TransactionTemplate(new DataSourceTransactionManager(publisher)).executeWithoutResult(status -> {
            JdbcPublicationTx tx = new JdbcPublicationTx(publisher);
            undecidedCount.set(tx.undecidedProposals(undecided.draftId()));
            acceptedUndecidedCount.set(tx.undecidedProposals(accepted.draftId()));
            List<AcceptedRule> rules = tx.acceptedRules(accepted.draftId());
            read.set(rules);
            PublisherRuleGuardsIT.insertVersions(JdbcClient.create(publisher), ids, accepted.draftId(), rules.size());
            tx.insertRules(RulesetVersionId.of(ids.ruleset()), rules.stream()
                    .map(r -> new PlannedRule(r.proposalId(), r.unitLocator(), draftRun, r.predicateJson(),
                            r.predicateHash(), r.supportingLocators(), RuleOrigin.ACCEPTED, null))
                    .toList(), new RecordedInstant(Instant.now()));
        });

        assertThat(undecidedCount.get()).isEqualTo(1);
        assertThat(acceptedUndecidedCount.get()).isZero();
        assertThat(read.get()).singleElement().satisfies(r -> {
            assertThat(r.proposalId()).isEqualTo(accepted.proposalId());
            assertThat(r.unitLocator()).isEqualTo("nist:ac-1");
            assertThat(r.supportingLocators()).containsExactly("nist:ac-1", "nist:catalog");
        });
        Map<String, Object> row = DB.admin().sql("""
                select predicate::text as predicate, predicate_hash, array_to_string(supporting_locators, ',') as locators
                from comply.catalog_rule where ruleset_version_id = :r""")
                .param("r", ids.ruleset()).query().singleRow();
        // the stored predicate is the text the hash was computed over
        assertThat(row.get("predicate_hash")).isEqualTo(
                ContentHash.of(((String) row.get("predicate")).getBytes(StandardCharsets.UTF_8)).value());
        assertThat(row.get("locators")).isEqualTo("nist:ac-1,nist:catalog");
    }

    @Test
    @Tag("AC-05")
    void AC05_aVerifierFailedProposalCountsAsUndecidedUntilItIsRejected() {
        AgentSeeds.Staged failed = AgentSeeds.stagedProposal(DB, "VERIFIER_FAILED", body());
        assertThat(undecided(failed)).isEqualTo(1);
        AgentSeeds.rejectProposal(DB, failed);
        assertThat(undecided(failed)).isZero();
    }

    int undecided(AgentSeeds.Staged staged) {
        return new TransactionTemplate(new DataSourceTransactionManager(publisher))
                .execute(status -> new JdbcPublicationTx(publisher).undecidedProposals(staged.draftId()));
    }
}
