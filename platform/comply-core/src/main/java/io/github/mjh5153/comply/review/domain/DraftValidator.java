package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Spec §5, catalog part. Returns fixed finding codes in declaration order; never document text (OBS-03). */
@Implements({"NORM-16", "OBS-03", "FR-07"})
public final class DraftValidator {
    private DraftValidator() {
    }

    public static List<FindingCode> check(DraftSnapshot draft, List<MemberRun> currentMembers) {
        Set<String> locators = new HashSet<>();
        boolean duplicate = false;
        for (UnitCheck unit : draft.units()) {
            duplicate |= !locators.add(unit.locator());
        }
        List<FindingCode> findings = new ArrayList<>();
        if (!draft.runSucceeded()) {
            findings.add(FindingCode.RUN_NOT_SUCCEEDED);
        }
        if (draft.units().stream().anyMatch(u -> !u.schemaValid())) {
            findings.add(FindingCode.UNIT_SCHEMA_INVALID);
        }
        if (draft.units().stream().anyMatch(u -> u.parentLocator() != null && !locators.contains(u.parentLocator()))) {
            findings.add(FindingCode.LOCATOR_MISSING);
        }
        if (duplicate) {
            findings.add(FindingCode.DUPLICATE_CITATION);
        }
        if (CatalogMembership.conflicts(currentMembers, draft.run())) {
            findings.add(FindingCode.CURRENT_CONFLICT);
        }
        if (CatalogMembership.stale(currentMembers, draft.run())) {
            findings.add(FindingCode.STALE_DRAFT);
        }
        return List.copyOf(findings);
    }
}
