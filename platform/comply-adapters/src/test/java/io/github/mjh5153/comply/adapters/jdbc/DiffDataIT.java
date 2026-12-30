package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.PublisherRuleGuardsIT.Ids;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.domain.CandidateKind;
import io.github.mjh5153.comply.review.domain.CatalogDiff;
import io.github.mjh5153.comply.review.domain.DiffCandidate;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffInputs;
import io.github.mjh5153.comply.review.domain.DiffOrigin;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DiffUnit;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** RKG-1: diff sides carry normalized text, and a computed diff is stored and read back equal. */
@Implements({"RKG-16", "RKG-17"})
class DiffDataIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    /** Its own date keeps these ids apart from the other classes' versions in the shared database. */
    static final AtomicInteger SEQUENCE = new AtomicInteger(8_000);
    static final Instant PUBLISHED = Instant.parse("2013-01-25T00:00:00Z");
    static final Instant EFFECTIVE = Instant.parse("2026-12-31T00:00:00.123456Z");

    record World(UUID before, UUID after, String loc, Ids from, Ids to) {
    }

    static Ids nextIds() {
        int n = SEQUENCE.incrementAndGet();
        return new Ids("catalog_2020_01_03_" + n, "ruleset_2020_01_03_" + n);
    }

    static UUID run(JdbcClient su, String key, Instant published, Instant effective) {
        UUID run = UUID.randomUUID();
        String hash = ContentHash.of(run.toString().getBytes(StandardCharsets.UTF_8)).value();
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    processed_at, source_published, source_effective)
                values (:run, 'diff-data-it', :key, :hash, 'ecfr-full-xml', 1, 'canonical/1', :hash, 'SUCCEEDED',
                    null, 3, now(), :pub, :eff)""")
                .param("run", run).param("key", key).param("hash", hash)
                .param("pub", published == null ? null : java.sql.Timestamp.from(published))
                .param("eff", effective == null ? null : java.sql.Timestamp.from(effective)).update();
        return run;
    }

    static void unit(JdbcClient su, UUID run, String locator, String parent, int ordinal, String kind, String body) {
        su.sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (:run, :loc, cast(:parent as text), :ord, :kind, cast(:body as jsonb))""")
                .param("run", run).param("loc", locator).param("parent", parent).param("ord", ordinal)
                .param("kind", kind).param("body", body).update();
    }

    static void version(JdbcClient su, Ids ids, UUID draft) {
        su.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, "
                + "published_at) values (:c, :d, null, 'diff-data-it', now())")
                .param("c", ids.catalog()).param("d", draft).update();
        su.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values (:r, :c, 1)").param("r", ids.ruleset()).param("c", ids.catalog()).update();
    }

    /** Two runs under a section: before has 164.1(a), 164.1(b); after reflows (a) and rewords (b). */
    static World seed() {
        JdbcClient su = DB.admin();
        String key = "diff-" + UUID.randomUUID().toString().substring(0, 8);
        // An ACCEPTED catalog_rule must sit at its proposal's locator, which the seeds fix at nist:ac-1.
        String loc = "nist:ac-1";
        UUID before = run(su, key + "-b", PUBLISHED, null);
        UUID after = run(su, key + "-a", PUBLISHED, EFFECTIVE);
        unit(su, before, loc, null, 1, "SECTION", "{\"title\":\"Access Control\",\"section\":\"164.312\"}");
        unit(su, before, loc + "/a", loc, 1, "REQUIREMENT", "{\"designator\":\"(a)\",\"text\":\"Keep audit logs.\"}");
        unit(su, before, loc + "/b", loc, 2, "REQUIREMENT", "{\"designator\":\"(b)\",\"text\":\"Review them.\"}");
        unit(su, after, loc, null, 1, "SECTION", "{\"title\":\"Access Control\",\"section\":\"164.312\"}");
        unit(su, after, loc + "/a", loc, 1, "REQUIREMENT", "{\"designator\":\"(a)\",\"text\":\"keep  AUDIT\\nlogs\"}");
        unit(su, after, loc + "/b", loc, 2, "REQUIREMENT",
                "{\"designator\":\"(b)\",\"text\":\"Review them daily.\",\"novel\":true}");
        unit(su, after, loc + "/c", loc, 3, "REQUIREMENT", "{\"designator\":\"(c)\",\"text\":\"Report incidents.\"}");

        AgentSeeds.Staged fromStaged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, fromStaged);
        AgentSeeds.Staged toStaged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, toStaged);
        Ids from = nextIds();
        Ids to = nextIds();
        // The ruleset's rule_count check is deferred to commit, so a version and its rules go in together.
        DataSource dataSource = DB.superuser().dataSource();
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(tx -> {
            JdbcClient jdbc = JdbcClient.create(dataSource);
            version(jdbc, from, fromStaged.draftId());
            version(jdbc, to, toStaged.draftId());
            PublisherRuleGuardsIT.insertRule(jdbc, from, fromStaged.proposalId(), loc);
            PublisherRuleGuardsIT.insertRule(jdbc, to, toStaged.proposalId(), loc);
        });
        return new World(before, after, loc, from, to);
    }

    @Test
    @Tag("RKG-17")
    void RKG17_aSideCarriesNormalizedTextBodyHashAndRunDates() {
        World w = seed();
        JdbcClient su = DB.admin();
        DiffSide side = DiffData.side(su, List.of(w.after()));

        assertThat(side.units()).extracting(DiffUnit::locator)
                .containsExactly(w.loc(), w.loc() + "/a", w.loc() + "/b", w.loc() + "/c");
        assertThat(side.units()).extracting(DiffUnit::bodyHash).containsExactlyElementsOf(
                CarryForwardData.units(su, List.of(w.after())).stream().map(u -> u.bodyHash()).toList());
        DiffUnit a = side.units().get(1);
        assertThat(a.normalizedText()).isEqualTo("keep audit logs");
        assertThat(a.formatHash()).isEqualTo(UnitText.of("REQUIREMENT",
                "{\"designator\":\"(a)\",\"text\":\"Keep audit logs.\"}").formatHash());
        assertThat(a.parent()).isEqualTo(w.loc());
        assertThat(a.ordinal()).isEqualTo(1);
        assertThat(a.kind()).isEqualTo("REQUIREMENT");
        assertThat(a.copy()).isFalse();
        DiffUnit unknownShape = side.units().get(2);
        assertThat(unknownShape.normalizedText()).isNull();
        assertThat(unknownShape.formatHash()).isNull();
        assertThat(side.units().get(0).normalizedText()).isEqualTo("access control");

        assertThat(side.runs()).hasSize(1);
        assertThat(side.runs().get(0).published()).isEqualTo(PUBLISHED);
        assertThat(side.runs().get(0).effective()).isEqualTo(EFFECTIVE);
        assertThat(DiffData.side(su, List.of(w.before())).runs().get(0).effective()).isNull();
        assertThat(DiffData.side(su, List.of())).isEqualTo(DiffSide.EMPTY);
    }

    @Test
    @Tag("RKG-16")
    void RKG16_aComputedDiffStoredAndReadBackIsEqual() {
        World w = seed();
        JdbcClient su = DB.admin();
        List<DiffRule> beforeRules = DiffData.rules(su, RulesetVersionId.of(w.from().ruleset()));
        List<DiffRule> afterRules = DiffData.rules(su, RulesetVersionId.of(w.to().ruleset()));
        assertThat(beforeRules).extracting(DiffRule::unitLocator).containsExactly(w.loc());
        DiffResult computed = CatalogDiff.compute(new DiffInputs(DiffData.side(su, List.of(w.before())),
                DiffData.side(su, List.of(w.after())), beforeRules, afterRules, false,
                Instant.now().truncatedTo(ChronoUnit.MICROS)));
        assertThat(computed.units()).isNotEmpty();
        assertThat(computed.rules()).isNotEmpty();
        assertThat(computed.runs()).hasSize(2);

        DiffHeader header = new DiffHeader(UUID.randomUUID(), CatalogVersionId.of(w.to().catalog()),
                CatalogVersionId.of(w.from().catalog()), RulesetVersionId.of(w.to().ruleset()),
                RulesetVersionId.of(w.from().ruleset()), DiffOrigin.BACKFILL,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        DiffData.insert(su, header, computed);

        StoredDiff stored = DiffData.stored(su, header.to()).orElseThrow();
        assertThat(stored.header()).isEqualTo(header);
        assertThat(stored.normalizerVersion()).isEqualTo(CatalogDiff.NORMALIZER_VERSION);
        assertThat(stored.result()).isEqualTo(computed);
        assertThat(DiffData.stored(su, header.from())).isEmpty();
    }

    @Test
    @Tag("RKG-16")
    void RKG16_aPlannedRuleGetsItsAfterRuleIdFromTheStoredRuleset() {
        World w = seed();
        JdbcClient su = DB.admin();
        List<DiffRule> planned = DiffData.rules(su, RulesetVersionId.of(w.to().ruleset())).stream()
                .map(r -> new DiffRule(r.unitLocator(), null, r.predicateHash(), r.origin())).toList();
        DiffResult computed = CatalogDiff.compute(new DiffInputs(DiffSide.EMPTY, DiffData.side(su, List.of(w.after())),
                List.of(), planned, false, Instant.now().truncatedTo(ChronoUnit.MICROS)));
        DiffHeader header = new DiffHeader(UUID.randomUUID(), CatalogVersionId.of(w.to().catalog()), null,
                RulesetVersionId.of(w.to().ruleset()), null, DiffOrigin.PUBLISH,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        DiffData.insert(su, header, computed);

        List<DiffRule> real = DiffData.rules(su, RulesetVersionId.of(w.to().ruleset()));
        StoredDiff stored = DiffData.stored(su, header.to()).orElseThrow();
        assertThat(stored.result().rules()).hasSize(real.size()).allSatisfy(row ->
                assertThat(row.afterRuleId()).isEqualTo(real.stream()
                        .filter(r -> r.unitLocator().equals(row.unitLocator())).findFirst().orElseThrow().ruleId()));
    }

    @Test
    @Tag("RKG-16")
    void RKG16_rowsReadBackInJavaStringOrderEvenWhereTheDatabaseOrdersLocatorsDifferently() {
        World w = seed();
        JdbcClient su = DB.admin();
        String key = "diff-" + UUID.randomUUID().toString().substring(0, 8);
        UUID before = run(su, key + "-b", PUBLISHED, null);
        UUID after = run(su, key + "-a", PUBLISHED, EFFECTIVE);
        // Java compares UTF-16 units, so the emoji (surrogate D83D) sorts before U+FF5E; the database compares code
        // points (and Cloud SQL's glibc collation differs again), so it puts U+FF5E first.
        String tilde = "nist:ac-1/x\uFF5E";
        String emoji = "nist:ac-1/x\uD83D\uDE00";
        String tildeY = "nist:ac-1/y\uFF5E";
        String emojiY = "nist:ac-1/y\uD83D\uDE00";
        unit(su, before, tilde, null, 1, "REQUIREMENT", "{\"designator\":\"(a)\",\"text\":\"Alpha one.\"}");
        unit(su, before, emoji, null, 2, "REQUIREMENT", "{\"designator\":\"(b)\",\"text\":\"Beta two.\"}");
        unit(su, after, tildeY, null, 1, "REQUIREMENT", "{\"designator\":\"(a)\",\"text\":\"Alpha one.\"}");
        unit(su, after, emojiY, null, 2, "REQUIREMENT", "{\"designator\":\"(b)\",\"text\":\"Beta two.\"}");

        // The test only proves something where the database's own order differs from Java's.
        assertThat(emoji.compareTo(tilde)).isNegative();
        assertThat(su.sql("select locator from comply.normalized_unit where run_id = :r order by locator")
                .param("r", before).query(String.class).list()).containsExactly(tilde, emoji);

        DiffResult computed = CatalogDiff.compute(new DiffInputs(DiffData.side(su, List.of(before)),
                DiffData.side(su, List.of(after)), List.of(), List.of(), false,
                Instant.now().truncatedTo(ChronoUnit.MICROS)));
        assertThat(computed.units()).extracting(u -> u.locator()).containsExactly(emoji, tilde, emojiY, tildeY);
        assertThat(computed.candidates()).hasSize(2);
        assertThat(computed.candidates().get(0).removedLocators()).containsExactly(emoji);

        DiffHeader header = new DiffHeader(UUID.randomUUID(), CatalogVersionId.of(w.to().catalog()),
                CatalogVersionId.of(w.from().catalog()), RulesetVersionId.of(w.to().ruleset()),
                RulesetVersionId.of(w.from().ruleset()), DiffOrigin.PUBLISH,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        DiffData.insert(su, header, computed);
        DiffResult stored = DiffData.stored(su, header.to()).orElseThrow().result();
        assertThat(stored.units()).isEqualTo(computed.units());
        assertThat(stored.candidates()).isEqualTo(computed.candidates());
        assertThat(stored).isEqualTo(computed);
    }

    @Test
    @Tag("RKG-18")
    void RKG18_aLargeAmbiguousRenumberCandidateStoresAndReadsBackWhole() {
        World w = seed();
        JdbcClient su = DB.admin();
        DiffResult base = CatalogDiff.compute(new DiffInputs(DiffData.side(su, List.of(w.before())),
                DiffData.side(su, List.of(w.after())), List.of(), List.of(), false,
                Instant.now().truncatedTo(ChronoUnit.MICROS)));
        // 300 locators a side of about 60 characters each: the arrays total far more than a btree entry can hold.
        List<String> removed = new java.util.ArrayList<>();
        List<String> added = new java.util.ArrayList<>();
        for (int i = 0; i < 300; i++) {
            removed.add("nist:reserved-removed-" + "r".repeat(30) + String.format("-%04d", i));
            added.add("nist:reserved-added-" + "a".repeat(32) + String.format("-%04d", i));
        }
        DiffCandidate big = new DiffCandidate(CandidateKind.RENUMBER, removed, added,
                ContentHash.of("Reserved.".getBytes(StandardCharsets.UTF_8)));
        DiffCandidate small = new DiffCandidate(CandidateKind.SPLIT, List.of("nist:z-1"), List.of("nist:z-2", "nist:z-3"),
                ContentHash.of("Other.".getBytes(StandardCharsets.UTF_8)));
        DiffResult computed = new DiffResult(base.units(), base.rules(), List.of(big, small), base.runs(),
                base.counts(), base.contentHash());

        DiffHeader header = new DiffHeader(UUID.randomUUID(), CatalogVersionId.of(w.to().catalog()),
                CatalogVersionId.of(w.from().catalog()), RulesetVersionId.of(w.to().ruleset()),
                RulesetVersionId.of(w.from().ruleset()), DiffOrigin.PUBLISH,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        DiffData.insert(su, header, computed);

        DiffResult stored = DiffData.stored(su, header.to()).orElseThrow().result();
        assertThat(stored.candidates()).containsExactly(big, small);
        assertThat(stored.candidates().get(0).removedLocators()).hasSize(300);
        assertThat(stored.candidates().get(0).addedLocators()).hasSize(300);
    }
}
