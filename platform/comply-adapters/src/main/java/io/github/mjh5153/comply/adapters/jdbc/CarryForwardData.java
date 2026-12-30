package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.CopyRun;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Loads CarryForwardInputs (spec §4) with the caller's connection and transaction: publication's SERIALIZABLE one,
 * or the review repository's read-only one. Body hashes are computed in SQL, so no unit text leaves the database.
 */
@Implements({"RKG-01", "RKG-03", "RKG-12", "RKG-14", "RKG-24"})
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
        List<BaseRule> base = baseRules(jdbc, oldRuns);
        return new CarryForwardInputs(newRun.runId(), units(jdbc, oldRuns), units(jdbc, newRuns), base,
                accepted(jdbc, draftId), decisions(jdbc, draftId), retired(jdbc, base));
    }

    /** Proposals with an effective RETIRE decision in a draft that was published (RKG-24). */
    static Set<UUID> retired(JdbcClient jdbc, List<BaseRule> base) {
        if (base.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("""
                        select e.base_proposal_id from (
                            select distinct on (d.draft_id, d.unit_locator) d.base_proposal_id, d.decision
                            from comply.rule_carry_decision d
                            join comply.catalog_version v on v.draft_id = d.draft_id
                            order by d.draft_id, d.unit_locator, d.decided_at desc, d.decision_id desc) e
                        where e.decision = 'RETIRE' and e.base_proposal_id = any(:p)""")
                .param("p", base.stream().map(BaseRule::proposalId).distinct().toArray(UUID[]::new))
                .query(UUID.class).list());
    }

    static List<CatalogUnit> units(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select u.run_id, u.locator, r.request_key = any(:copyKeys) as copy,
                               'sha256:' || encode(sha256(convert_to(u.body::text, 'UTF8')), 'hex') as body_hash
                        from comply.normalized_unit u join comply.normalization_run r on r.run_id = u.run_id
                        where u.run_id = any(:runs) order by u.locator, copy, u.run_id""")
                .param("runs", runs.toArray(UUID[]::new))
                .param("copyKeys", CopyRun.REQUEST_KEYS.toArray(String[]::new))
                .query((rs, n) -> new CatalogUnit(rs.getString("locator"), rs.getObject("run_id", UUID.class),
                        ContentHash.parse(rs.getString("body_hash")), rs.getBoolean("copy")))
                .list();
    }

    /**
     * For each run, its rules in the newest ruleset that holds any. This also recovers rules dropped before V15. A rule
     * from an older ruleset is not offered when the current ruleset already has a rule at its locator: RKG-0b, a copy's
     * rule replaced the run's, or a copy's own rule moved to the crawler run.
     */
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
                          and (c.ruleset_version_id = (select ruleset_version_id from comply.current_published)
                               or not exists (
                                   select 1 from comply.catalog_rule cur
                                   where cur.ruleset_version_id = (select ruleset_version_id from comply.current_published)
                                     and cur.unit_locator = c.unit_locator))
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
