package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Loads CarryForwardInputs (spec §4) with the caller's connection and transaction: publication's SERIALIZABLE one,
 * or the review repository's read-only one. Body hashes are computed in SQL, so no unit text leaves the database.
 */
@Implements({"RKG-01", "RKG-03"})
final class CarryForwardData {
    private CarryForwardData() {
    }

    static CarryForwardInputs inputs(JdbcClient jdbc, UUID draftId, MemberRun newRun, List<MemberRun> current) {
        List<UUID> oldRuns = current.stream().map(MemberRun::runId).toList();
        List<UUID> newRuns = new ArrayList<>();
        for (MemberRun m : current) {
            boolean sameRequest = m.sourceId().equals(newRun.sourceId()) && m.requestKey().equals(newRun.requestKey());
            if (!sameRequest) {
                newRuns.add(m.runId());
            }
        }
        newRuns.add(newRun.runId());
        return new CarryForwardInputs(newRun.runId(), units(jdbc, oldRuns), units(jdbc, newRuns),
                baseRules(jdbc, oldRuns), accepted(jdbc, draftId), decisions(jdbc, draftId));
    }

    static List<CatalogUnit> units(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select run_id, locator,
                               'sha256:' || encode(sha256(convert_to(body::text, 'UTF8')), 'hex') as body_hash
                        from comply.normalized_unit where run_id = any(:runs) order by locator, run_id""")
                .param("runs", runs.toArray(UUID[]::new))
                .query((rs, n) -> new CatalogUnit(rs.getString("locator"), rs.getObject("run_id", UUID.class),
                        ContentHash.parse(rs.getString("body_hash"))))
                .list();
    }

    /** For each run, its rules in the newest ruleset that holds any: this also recovers rules dropped before V15. */
    static List<BaseRule> baseRules(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select c.rule_id, c.run_id, c.proposal_id, c.unit_locator, c.predicate::text as predicate,
                               c.predicate_hash, c.supporting_locators
                        from comply.catalog_rule c
                        where c.run_id = any(:runs)
                          and c.ruleset_version_id = (
                              select c2.ruleset_version_id
                              from comply.catalog_rule c2
                              join comply.ruleset_version rv on rv.ruleset_version_id = c2.ruleset_version_id
                              join comply.catalog_version cv on cv.catalog_version_id = rv.catalog_version_id
                              where c2.run_id = c.run_id
                              order by cv.published_at desc, cv.catalog_version_id desc
                              limit 1)
                        order by c.unit_locator""")
                .param("runs", runs.toArray(UUID[]::new))
                .query((rs, n) -> new BaseRule(rs.getObject("rule_id", UUID.class), rs.getObject("run_id", UUID.class),
                        rs.getObject("proposal_id", UUID.class), rs.getString("unit_locator"), rs.getString("predicate"),
                        ContentHash.parse(rs.getString("predicate_hash")),
                        List.of((String[]) rs.getArray("supporting_locators").getArray())))
                .list();
    }

    static List<AcceptedRule> accepted(JdbcClient jdbc, UUID draftId) {
        return jdbc.sql("""
                        select proposal_id, unit_locator, (body -> 'predicate')::text as predicate,
                               array(select jsonb_array_elements_text(body -> 'supportingLocators')) as locators
                        from comply.rule_proposal
                        where draft_id = :d and status = 'ACCEPTED'
                        order by unit_locator, proposal_id""")
                .param("d", draftId)
                .query((rs, n) -> {
                    String predicate = rs.getString("predicate");
                    return new AcceptedRule(rs.getObject("proposal_id", UUID.class), rs.getString("unit_locator"),
                            predicate, ContentHash.of(predicate.getBytes(StandardCharsets.UTF_8)),
                            List.of((String[]) rs.getArray("locators").getArray()));
                })
                .list();
    }

    static List<CarryDecision> decisions(JdbcClient jdbc, UUID draftId) {
        return jdbc.sql("""
                        select decision_id, unit_locator, base_rule_id, base_proposal_id, base_hash, decision, reason,
                               subject_ref, decided_at
                        from comply.rule_carry_decision where draft_id = :d
                        order by unit_locator, decided_at, decision_id""")
                .param("d", draftId)
                .query((rs, n) -> new CarryDecision(rs.getObject("decision_id", UUID.class), draftId,
                        rs.getString("unit_locator"), rs.getObject("base_rule_id", UUID.class),
                        rs.getObject("base_proposal_id", UUID.class),
                        ContentHash.parse(rs.getString("base_hash")), CarryChoice.valueOf(rs.getString("decision")),
                        CarryReason.valueOf(rs.getString("reason")), rs.getString("subject_ref"),
                        new RecordedInstant(rs.getObject("decided_at", OffsetDateTime.class).toInstant())))
                .list();
    }
}
