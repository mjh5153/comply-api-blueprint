package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CandidateKind;
import io.github.mjh5153.comply.review.domain.CatalogDiff;
import io.github.mjh5153.comply.review.domain.CopyRun;
import io.github.mjh5153.comply.review.domain.DiffCandidate;
import io.github.mjh5153.comply.review.domain.DiffCounts;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffOrigin;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffRuleRow;
import io.github.mjh5153.comply.review.domain.DiffRun;
import io.github.mjh5153.comply.review.domain.DiffRunRow;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DiffUnit;
import io.github.mjh5153.comply.review.domain.DiffUnitRow;
import io.github.mjh5153.comply.review.domain.EffectiveFlag;
import io.github.mjh5153.comply.review.domain.RuleChange;
import io.github.mjh5153.comply.review.domain.RuleOrigin;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.review.domain.UnitChange;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.sql.Array;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Diff sides, rulesets and stored diffs (spec §8–§9), with the caller's connection and transaction. */
@Implements({"RKG-16", "RKG-17", "RKG-19", "RKG-22"})
final class DiffData {
    private DiffData() {
    }

    static DiffSide side(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return DiffSide.EMPTY;
        }
        UUID[] ids = runs.toArray(UUID[]::new);
        List<DiffUnit> units = jdbc.sql("""
                        select u.run_id, u.locator, u.parent_locator, u.ordinal, u.kind, u.body::text as body,
                               r.request_key = any(:copyKeys) as copy,
                               'sha256:' || encode(sha256(convert_to(u.body::text, 'UTF8')), 'hex') as body_hash
                        from comply.normalized_unit u join comply.normalization_run r on r.run_id = u.run_id
                        where u.run_id = any(:runs) order by u.locator, copy, u.run_id""")
                .param("runs", ids).param("copyKeys", CopyRun.REQUEST_KEYS.toArray(String[]::new))
                .query((rs, n) -> {
                    String kind = rs.getString("kind");
                    UnitText.Normalized t = UnitText.of(kind, rs.getString("body"));
                    return new DiffUnit(rs.getString("locator"), rs.getObject("run_id", UUID.class),
                            rs.getBoolean("copy"), ContentHash.parse(rs.getString("body_hash")),
                            rs.getString("parent_locator"), rs.getInt("ordinal"), kind, t.text(), t.formatHash());
                })
                .list();
        List<DiffRun> dated = jdbc.sql("""
                        select run_id, source_id, request_key, source_published, source_effective
                        from comply.normalization_run where run_id = any(:runs) order by run_id""")
                .param("runs", ids)
                .query((rs, n) -> new DiffRun(rs.getObject("run_id", UUID.class), rs.getString("source_id"),
                        rs.getString("request_key"), instant(rs.getObject("source_published", OffsetDateTime.class)),
                        instant(rs.getObject("source_effective", OffsetDateTime.class))))
                .list();
        return new DiffSide(units, dated);
    }

    static List<DiffRule> rules(JdbcClient jdbc, RulesetVersionId ruleset) {
        return jdbc.sql("""
                        select unit_locator, rule_id, predicate_hash, origin from comply.catalog_rule
                        where ruleset_version_id = :r order by unit_locator""")
                .param("r", ruleset.value())
                .query((rs, n) -> new DiffRule(rs.getString("unit_locator"), rs.getObject("rule_id", UUID.class),
                        ContentHash.parse(rs.getString("predicate_hash")), RuleOrigin.valueOf(rs.getString("origin"))))
                .list();
    }

    static void insert(JdbcClient jdbc, DiffHeader h, DiffResult r) {
        DiffCounts c = r.counts();
        jdbc.sql("""
                        insert into comply.catalog_diff (diff_id, to_catalog_version_id, from_catalog_version_id,
                            to_ruleset_version_id, from_ruleset_version_id, normalizer_version, content_hash,
                            unit_added, unit_removed, unit_text_changed, unit_format_only, unit_moved, rule_new,
                            rule_carried, rule_changed, rule_reaccepted, rule_retired, rule_not_carried,
                            candidate_count, computed_at, source)
                        values (:id, :to, cast(:from as text), :toRuleset, cast(:fromRuleset as text), :nv, :hash,
                            :ua, :ur, :utc, :ufo, :um, :rn, :rc, :rch, :rra, :rr, :rnc, :cc, :at, :source)""")
                .param("id", h.diffId()).param("to", h.to().value())
                .param("from", h.from() == null ? null : h.from().value())
                .param("toRuleset", h.toRuleset().value())
                .param("fromRuleset", h.fromRuleset() == null ? null : h.fromRuleset().value())
                .param("nv", CatalogDiff.NORMALIZER_VERSION).param("hash", r.contentHash().value())
                .param("ua", c.unitAdded()).param("ur", c.unitRemoved()).param("utc", c.unitTextChanged())
                .param("ufo", c.unitFormatOnly()).param("um", c.unitMoved()).param("rn", c.ruleNew())
                .param("rc", c.ruleCarried()).param("rch", c.ruleChanged()).param("rra", c.ruleReaccepted())
                .param("rr", c.ruleRetired()).param("rnc", c.ruleNotCarried()).param("cc", c.candidateCount())
                .param("at", offset(h.computedAt())).param("source", h.origin().name()).update();
        for (DiffUnitRow u : r.units()) {
            jdbc.sql("""
                            insert into comply.catalog_diff_unit (diff_id, locator, change_kind, moved, reordered,
                                before_run_id, after_run_id, before_body_hash, after_body_hash, before_parent,
                                after_parent, before_kind, after_kind, effective_flag, significance_reviewed)
                            values (:id, :loc, :kind, :moved, :reordered, cast(:br as uuid), cast(:ar as uuid),
                                cast(:bh as text), cast(:ah as text), cast(:bp as text), cast(:ap as text),
                                cast(:bk as text), cast(:ak as text), cast(:ef as text), false)""")
                    .param("id", h.diffId()).param("loc", u.locator()).param("kind", u.change().name())
                    .param("moved", u.moved()).param("reordered", u.reordered())
                    .param("br", u.beforeRunId()).param("ar", u.afterRunId())
                    .param("bh", hash(u.beforeBodyHash())).param("ah", hash(u.afterBodyHash()))
                    .param("bp", u.beforeParent()).param("ap", u.afterParent())
                    .param("bk", u.beforeKind()).param("ak", u.afterKind())
                    .param("ef", u.effectiveFlag() == null ? null : u.effectiveFlag().name()).update();
        }
        for (DiffRuleRow rr : r.rules()) {
            boolean noAfter = rr.change() == RuleChange.RETIRED || rr.change() == RuleChange.NOT_CARRIED;
            jdbc.sql("""
                            insert into comply.catalog_diff_rule (diff_id, unit_locator, rule_change, before_rule_id,
                                after_rule_id, before_predicate_hash, after_predicate_hash)
                            values (:id, :loc, :change, cast(:br as uuid),
                                case when :noAfter then null else coalesce(cast(:ar as uuid),
                                    (select rule_id from comply.catalog_rule
                                     where ruleset_version_id = :toRuleset and unit_locator = :loc)) end,
                                cast(:bh as text), cast(:ah as text))""")
                    .param("id", h.diffId()).param("loc", rr.unitLocator()).param("change", rr.change().name())
                    .param("br", rr.beforeRuleId()).param("ar", noAfter ? null : rr.afterRuleId())
                    .param("noAfter", noAfter).param("toRuleset", h.toRuleset().value())
                    .param("bh", hash(rr.beforePredicateHash())).param("ah", hash(rr.afterPredicateHash())).update();
        }
        for (DiffCandidate k : r.candidates()) {
            jdbc.sql("""
                            insert into comply.catalog_diff_candidate (diff_id, candidate_kind, removed_locators,
                                added_locators, normalized_hash)
                            values (:id, :kind, :removed, :added, :hash)""")
                    .param("id", h.diffId()).param("kind", k.kind().name())
                    .param("removed", k.removedLocators().toArray(String[]::new))
                    .param("added", k.addedLocators().toArray(String[]::new))
                    .param("hash", k.normalizedHash().value()).update();
        }
        for (DiffRunRow run : r.runs()) {
            jdbc.sql("""
                            insert into comply.catalog_diff_run (diff_id, side, run_id, source_id, request_key,
                                source_published, source_effective)
                            values (:id, :side, :run, :source, :key, cast(:pub as timestamptz),
                                cast(:eff as timestamptz))""")
                    .param("id", h.diffId()).param("side", run.side()).param("run", run.runId())
                    .param("source", run.sourceId()).param("key", run.requestKey())
                    .param("pub", offset(run.published())).param("eff", offset(run.effective())).update();
        }
    }

    static Optional<StoredDiff> stored(JdbcClient jdbc, CatalogVersionId catalog) {
        record Head(DiffHeader header, int normalizerVersion, DiffCounts counts, ContentHash contentHash) {
        }
        Optional<Head> head = jdbc.sql("""
                        select diff_id, to_catalog_version_id, from_catalog_version_id, to_ruleset_version_id,
                               from_ruleset_version_id, normalizer_version, content_hash, unit_added, unit_removed,
                               unit_text_changed, unit_format_only, unit_moved, rule_new, rule_carried, rule_changed,
                               rule_reaccepted, rule_retired, rule_not_carried, candidate_count, computed_at, source
                        from comply.catalog_diff where to_catalog_version_id = :c""")
                .param("c", catalog.value())
                .query((rs, n) -> {
                    String from = rs.getString("from_catalog_version_id");
                    String fromRuleset = rs.getString("from_ruleset_version_id");
                    DiffHeader header = new DiffHeader(rs.getObject("diff_id", UUID.class),
                            CatalogVersionId.of(rs.getString("to_catalog_version_id")),
                            from == null ? null : CatalogVersionId.of(from),
                            RulesetVersionId.of(rs.getString("to_ruleset_version_id")),
                            fromRuleset == null ? null : RulesetVersionId.of(fromRuleset),
                            DiffOrigin.valueOf(rs.getString("source")),
                            instant(rs.getObject("computed_at", OffsetDateTime.class)));
                    DiffCounts counts = new DiffCounts(rs.getInt("unit_added"), rs.getInt("unit_removed"),
                            rs.getInt("unit_text_changed"), rs.getInt("unit_format_only"), rs.getInt("unit_moved"),
                            rs.getInt("rule_new"), rs.getInt("rule_carried"), rs.getInt("rule_changed"),
                            rs.getInt("rule_reaccepted"), rs.getInt("rule_retired"), rs.getInt("rule_not_carried"),
                            rs.getInt("candidate_count"));
                    return new Head(header, rs.getInt("normalizer_version"), counts,
                            ContentHash.parse(rs.getString("content_hash")));
                })
                .optional();
        if (head.isEmpty()) {
            return Optional.empty();
        }
        UUID id = head.get().header().diffId();
        List<DiffUnitRow> units = jdbc.sql("""
                        select locator, change_kind, moved, reordered, before_run_id, after_run_id, before_body_hash,
                               after_body_hash, before_parent, after_parent, before_kind, after_kind, effective_flag
                        from comply.catalog_diff_unit where diff_id = :d order by locator""")
                .param("d", id)
                .query((rs, n) -> {
                    String flag = rs.getString("effective_flag");
                    return new DiffUnitRow(rs.getString("locator"), UnitChange.valueOf(rs.getString("change_kind")),
                            rs.getBoolean("moved"), rs.getBoolean("reordered"),
                            rs.getObject("before_run_id", UUID.class), rs.getObject("after_run_id", UUID.class),
                            parse(rs.getString("before_body_hash")), parse(rs.getString("after_body_hash")),
                            rs.getString("before_parent"), rs.getString("after_parent"),
                            rs.getString("before_kind"), rs.getString("after_kind"),
                            flag == null ? null : EffectiveFlag.valueOf(flag));
                }).list();
        List<DiffRuleRow> rules = jdbc.sql("""
                        select unit_locator, rule_change, before_rule_id, after_rule_id, before_predicate_hash,
                               after_predicate_hash
                        from comply.catalog_diff_rule where diff_id = :d order by unit_locator""")
                .param("d", id)
                .query((rs, n) -> new DiffRuleRow(rs.getString("unit_locator"),
                        RuleChange.valueOf(rs.getString("rule_change")), rs.getObject("before_rule_id", UUID.class),
                        rs.getObject("after_rule_id", UUID.class), parse(rs.getString("before_predicate_hash")),
                        parse(rs.getString("after_predicate_hash"))))
                .list();
        List<DiffCandidate> candidates = jdbc.sql("""
                        select candidate_kind, removed_locators, added_locators, normalized_hash
                        from comply.catalog_diff_candidate where diff_id = :d
                        order by array_position(array['RENUMBER','SPLIT','MERGE'], candidate_kind),
                                 removed_locators, added_locators""")
                .param("d", id)
                .query((rs, n) -> new DiffCandidate(CandidateKind.valueOf(rs.getString("candidate_kind")),
                        strings(rs.getArray("removed_locators")), strings(rs.getArray("added_locators")),
                        ContentHash.parse(rs.getString("normalized_hash"))))
                .list();
        List<DiffRunRow> runs = jdbc.sql("""
                        select side, run_id, source_id, request_key, source_published, source_effective
                        from comply.catalog_diff_run where diff_id = :d
                        order by array_position(array['BEFORE','AFTER'], side), run_id::text""")
                .param("d", id)
                .query((rs, n) -> new DiffRunRow(rs.getString("side"), rs.getObject("run_id", UUID.class),
                        rs.getString("source_id"), rs.getString("request_key"),
                        instant(rs.getObject("source_published", OffsetDateTime.class)),
                        instant(rs.getObject("source_effective", OffsetDateTime.class))))
                .list();
        Head h = head.get();
        // The database collation is not Java's String order, which CatalogDiff uses: re-sort exactly as it does.
        units = units.stream().sorted(Comparator.comparing(DiffUnitRow::locator)).toList();
        rules = rules.stream().sorted(Comparator.comparing(DiffRuleRow::unitLocator)).toList();
        candidates = candidates.stream().sorted(Comparator.comparing(DiffCandidate::kind)
                .thenComparing(c -> String.join("\u0000", c.removedLocators()))
                .thenComparing(c -> String.join("\u0000", c.addedLocators()))).toList();
        runs = runs.stream().sorted(Comparator.comparing((DiffRunRow r) -> r.side().equals("BEFORE") ? 0 : 1)
                .thenComparing(r -> r.runId().toString())).toList();
        return Optional.of(new StoredDiff(h.header(), h.normalizerVersion(),
                new DiffResult(units, rules, candidates, runs, h.counts(), h.contentHash())));
    }

    private static List<String> strings(Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }

    private static String hash(ContentHash h) {
        return h == null ? null : h.value();
    }

    private static ContentHash parse(String s) {
        return s == null ? null : ContentHash.parse(s);
    }

    private static OffsetDateTime offset(Instant t) {
        return t == null ? null : t.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
