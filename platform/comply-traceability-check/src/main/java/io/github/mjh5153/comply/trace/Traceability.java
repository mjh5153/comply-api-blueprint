package io.github.mjh5153.comply.trace;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Implements({"DEC-TRACE", "PROC-02", "PROC-10"})
public final class Traceability {

    /** testOutcomes: class#method to PASSED, FAILED, SKIPPED or NOT RUN. verified: evidence is complete. */
    public record Entry(RequirementRow row, String state, Map<String, String> testOutcomes,
                        List<String> codeLocations, boolean verified) {
        public List<String> tests() {
            return List.copyOf(testOutcomes.keySet());
        }
    }

    public record Result(List<String> errors, Map<String, Entry> entries, boolean freshnessChecked) {
        public Entry entry(String id) {
            return entries.get(id);
        }
    }

    private Traceability() {
    }

    /**
     * buildStart null means report freshness is not checked (every report counts). selfTest is the key
     * (class#method) of the test running this evaluation, or null: its own report cannot exist yet, so it
     * is left out of test-to-row mapping and outcome checks. It is still subject to the naming rules.
     */
    public static Result evaluate(Path repoRoot, Path spec, Path source, String currentPhase, boolean gate,
                                  java.time.Instant buildStart, String selfTest) throws Exception {
        SpecRegister register = SpecRegister.parse(Files.readString(spec));
        byte[] sourceBytes = Files.readAllBytes(source);
        List<String> errors = new ArrayList<>(RegisterRules.check(
                register, new String(sourceBytes, java.nio.charset.StandardCharsets.UTF_8), Hashing.sha256Hex(sourceBytes)));
        Map<String, RequirementRow> byFlat = register.byFlatId();
        Set<String> knownIds = new LinkedHashSet<>();
        register.rows().forEach(r -> knownIds.add(r.id()));

        Path platform = repoRoot.resolve("platform");
        List<TestMethod> tests = Files.isDirectory(platform) ? TestScanner.scan(platform) : List.of();
        Map<String, List<TestMethod>> testsById = new LinkedHashMap<>();
        for (TestMethod t : tests) {
            Set<String> prefixIds = new LinkedHashSet<>();
            String[] tokens = t.name().split("_");
            int i = 0;
            for (; i < tokens.length && tokens[i].matches("[A-Z][A-Z0-9]*"); i++) {
                RequirementRow row = byFlat.get(tokens[i]);
                if (row == null) {
                    errors.add("rule 5: " + t.key() + " cites unknown id " + tokens[i]);
                } else {
                    prefixIds.add(row.id());
                }
            }
            String description = String.join("_", java.util.Arrays.copyOfRange(tokens, i, tokens.length));
            if (i == 0 || !description.matches("[a-z][A-Za-z0-9]*")) {
                errors.add("rule 4: " + t.key() + " lacks ID prefix + lowerCamel description");
            }
            for (String tag : t.tags()) {
                if (!knownIds.contains(tag)) {
                    errors.add("rule 5: " + t.key() + " tag cites unknown id " + tag);
                }
            }
            if (i > 0 && !prefixIds.equals(t.tags())) {
                errors.add("rule 4: " + t.key() + " tags " + t.tags() + " differ from name prefix " + prefixIds);
            }
            if (t.key().equals(selfTest)) {
                continue;
            }
            prefixIds.forEach(id -> testsById.computeIfAbsent(id, k -> new ArrayList<>()).add(t));
        }

        Map<String, List<String>> code = CodeScanner.scan(repoRoot);
        code.keySet().stream().filter(id -> !knownIds.contains(id))
                .forEach(id -> errors.add("rule 5: code cites unknown id " + id + " at " + code.get(id)));

        Map<String, TestReports.Outcome> outcomes = Files.isDirectory(platform) ? TestReports.read(platform, buildStart) : Map.of();
        EvidenceIndex evidence = EvidenceIndex.of(repoRoot);

        Map<String, Entry> entries = new LinkedHashMap<>();
        for (RequirementRow row : register.rows()) {
            List<TestMethod> mapped = testsById.getOrDefault(row.id(), List.of());
            List<String> locations = code.getOrDefault(row.id(), List.of());
            List<String> problems = new ArrayList<>();
            String v = row.verification();
            if (v.equals(Phase.NONE)) {
                // DEFERRED/REJECTED with no phase: nothing to verify (RegisterRules enforces the status).
            } else if (v.equals("T")) {
                if (mapped.isEmpty()) {
                    problems.add("no test");
                }
                if (locations.isEmpty()) {
                    problems.add("no @Implements/implements: location");
                }
            } else if (v.startsWith("A:")) {
                if (!evidence.adrMentions(v.substring(2), row.id())) {
                    problems.add(v.substring(2) + " missing or does not cite " + row.id());
                }
            } else if (v.equals("C")) {
                if (locations.isEmpty() && mapped.isEmpty()) {
                    problems.add("no config check location");
                }
            } else if (v.equals("P")) {
                if (!evidence.evidenceMentions(row.id())) {
                    problems.add("no evidence record cites " + row.id());
                }
            } else {
                errors.add("rule 3: " + row.id() + " has unknown verification " + v);
            }
            Map<String, String> testOutcomes = new LinkedHashMap<>();
            for (TestMethod t : mapped) {
                TestReports.Outcome o = outcomes.get(t.key());
                testOutcomes.put(t.key(), o == null ? "NOT RUN" : o.name());
                if (o != TestReports.Outcome.PASSED) {
                    problems.add(t.key() + " " + (o == null ? "NOT RUN" : o));
                }
            }
            boolean due = Phase.isDue(row.phase(), currentPhase);
            boolean verified = problems.isEmpty();
            if (row.isImplemented() && !verified) {
                errors.add("rule 6: " + row.id() + " IMPLEMENTED but " + String.join("; ", problems));
            }
            if (due && !row.isDeferredOrRejected() && !evidence.planMentions(row.id())) {
                errors.add("rule 7: " + row.id() + " (phase " + row.phase() + ") is not named in any plan");
            }
            if (gate && due && !row.isDeferredOrRejected() && !(row.isImplemented() && verified)) {
                errors.add("gate: " + row.id() + " is " + row.status() + (verified ? "" : " / " + problems));
            }
            String state = row.isDeferredOrRejected() ? "deferred" : !due ? "pending"
                    : !verified ? "open" : row.isImplemented() ? "verified" : "ready";
            entries.put(row.id(), new Entry(row, state, testOutcomes, locations, verified));
        }
        return new Result(errors, entries, buildStart != null);
    }
}
