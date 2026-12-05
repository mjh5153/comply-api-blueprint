package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Spec §5: the proposal page must not scan rule_proposal sequentially on a draft with 15,000 proposals. */
@Implements({"RGW-API-06"})
class ReviewReadPlanIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String BODY = "{\"schemaVersion\":\"rule-proposal/1\",\"unitLocator\":\"nist:ac-1\","
            + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"MEDIUM\"},"
            + "\"supportingLocators\":[\"nist:ac-1\",\"nist:catalog\",\"nist:missing\"]}";

    @Test
    @Tag("RGW-API-06")
    void RGWAPI06_proposalPagesUseAnIndexOnADraftWithFifteenThousandProposals() throws IOException {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.bulkProposals(DB, staged, 15_000);
        JdbcClient superuser = JdbcClient.create(DB.superuser().dataSource());
        superuser.sql("analyze comply.rule_proposal").update();

        String first = plan(superuser, JdbcReviewReadRepository.proposalPageSql(false, false), staged, null);
        String next = plan(superuser, JdbcReviewReadRepository.proposalPageSql(false, true), staged, "nist:bulk-07500");
        Files.writeString(Path.of("target", "rgw-1-explain.txt"),
                "first page:\n" + first + "\n\nnext page:\n" + next + "\n");

        assertThat(first).doesNotContain("Seq Scan on rule_proposal");
        assertThat(next).doesNotContain("Seq Scan on rule_proposal");
        assertThat(first).contains("rule_proposal_by_draft_locator");
        assertThat(next).contains("rule_proposal_by_draft_locator");
    }

    private static String plan(JdbcClient jdbc, String sql, AgentSeeds.Staged staged, String afterLocator) {
        JdbcClient.StatementSpec spec = jdbc.sql("explain " + sql).param("d", staged.draftId()).param("fetch", 26);
        if (afterLocator != null) {
            spec = spec.param("locator", afterLocator).param("proposalId", new UUID(0, 0));
        }
        return String.join("\n", spec.query(String.class).list());
    }
}
