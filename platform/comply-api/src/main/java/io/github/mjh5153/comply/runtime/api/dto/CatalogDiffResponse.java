package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.DiffPreview;
import io.github.mjh5153.comply.review.domain.CatalogDiff;
import io.github.mjh5153.comply.review.domain.DiffCandidate;
import io.github.mjh5153.comply.review.domain.DiffCounts;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRuleRow;
import io.github.mjh5153.comply.review.domain.DiffRunRow;
import io.github.mjh5153.comply.review.domain.DiffUnitRow;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A catalog diff, previewed for a draft or stored for a published version; never any unit text (RKG-22). */
@Implements({"RKG-22"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CatalogDiffResponse(String kind, String fromCatalogVersionId, String toCatalogVersionId,
                                  int normalizerVersion, String contentHash, String computedAt, String source,
                                  List<String> findings, boolean rulesIncluded, Counts counts, List<Unit> units,
                                  List<Rule> rules, List<Candidate> candidates, List<Run> runs) {
    public record Counts(int unitAdded, int unitRemoved, int unitTextChanged, int unitFormatOnly, int unitMoved,
                         int ruleNew, int ruleCarried, int ruleChanged, int ruleReaccepted, int ruleRetired,
                         int ruleNotCarried, int candidateCount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Unit(String locator, String changeKind, boolean moved, boolean reordered, String beforeRunId,
                       String afterRunId, String beforeBodyHash, String afterBodyHash, String beforeParent,
                       String afterParent, String beforeKind, String afterKind, String effectiveFlag,
                       boolean significanceReviewed) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(String unitLocator, String ruleChange, String beforeRuleId, String afterRuleId,
                       String beforePredicateHash, String afterPredicateHash) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Candidate(String kind, List<String> removedLocators, List<String> addedLocators,
                            String normalizedHash) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Run(String side, String runId, String sourceId, String requestKey, String sourcePublished,
                      String sourceEffective) {
    }

    public static CatalogDiffResponse preview(DiffPreview p) {
        DiffResult r = p.result();
        return new CatalogDiffResponse("DRAFT_PREVIEW", id(p.against()), null, CatalogDiff.NORMALIZER_VERSION, hash(r.contentHash()), null, null,
                p.findings().stream().map(FindingCode::name).toList(), p.rulesIncluded(), counts(r.counts()),
                units(r), rules(r), candidates(r), runs(r));
    }

    public static CatalogDiffResponse stored(StoredDiff d) {
        DiffResult r = d.result();
        return new CatalogDiffResponse("STORED", id(d.header().from()), id(d.header().to()), d.normalizerVersion(),
                hash(r.contentHash()), d.header().computedAt().toString(), d.header().origin().name(), List.of(), true,
                counts(r.counts()), units(r), rules(r), candidates(r), runs(r));
    }

    private static Counts counts(DiffCounts c) {
        return new Counts(c.unitAdded(), c.unitRemoved(), c.unitTextChanged(), c.unitFormatOnly(), c.unitMoved(),
                c.ruleNew(), c.ruleCarried(), c.ruleChanged(), c.ruleReaccepted(), c.ruleRetired(), c.ruleNotCarried(),
                c.candidateCount());
    }

    private static List<Unit> units(DiffResult r) {
        return r.units().stream().map((DiffUnitRow u) -> new Unit(u.locator(), u.change().name(), u.moved(), u.reordered(),
                        id(u.beforeRunId()), id(u.afterRunId()), hash(u.beforeBodyHash()), hash(u.afterBodyHash()),
                        u.beforeParent(), u.afterParent(), u.beforeKind(), u.afterKind(),
                        u.effectiveFlag() == null ? null : u.effectiveFlag().name(), false)).toList();
    }

    private static List<Rule> rules(DiffResult r) {
        return r.rules().stream().map((DiffRuleRow x) -> new Rule(x.unitLocator(), x.change().name(),
                id(x.beforeRuleId()), id(x.afterRuleId()), hash(x.beforePredicateHash()),
                hash(x.afterPredicateHash()))).toList();
    }

    private static List<Candidate> candidates(DiffResult r) {
        return r.candidates().stream().map((DiffCandidate x) -> new Candidate(x.kind().name(), x.removedLocators(),
                x.addedLocators(), hash(x.normalizedHash()))).toList();
    }

    private static List<Run> runs(DiffResult r) {
        return r.runs().stream().map((DiffRunRow x) -> new Run(x.side(), id(x.runId()), x.sourceId(), x.requestKey(),
                time(x.published()), time(x.effective()))).toList();
    }

    private static String id(CatalogVersionId v) {
        return v == null ? null : v.value();
    }

    private static String id(UUID v) {
        return v == null ? null : v.toString();
    }

    private static String hash(ContentHash h) {
        return h == null ? null : h.value();
    }

    private static String time(Instant t) {
        return t == null ? null : t.toString();
    }
}
