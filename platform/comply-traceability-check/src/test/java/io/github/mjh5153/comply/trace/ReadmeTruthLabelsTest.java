package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** AC-18 and PROC-09: the platform README's capability labels agree with the register; it never claims readiness. */
@Implements({"AC-18", "PROC-09"})
class ReadmeTruthLabelsTest {
    static final String UMBRELLA = "docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md";
    static final String LOAD_REPORT = "docs/superpowers/evidence/P5a-load.md";
    static final Pattern ROW = Pattern.compile("^\\| ([^|]+?) \\| (Implemented|Measured \\(locally\\)|Planned|Excluded) \\| ([^|]+?) \\| ([^|]*?) \\|$");

    record Capability(String name, String label, List<String> cited, String evidence) {
    }

    static List<Capability> capabilities(String readme) {
        List<Capability> rows = new ArrayList<>();
        for (String line : readme.lines().toList()) {
            Matcher m = ROW.matcher(line);
            if (m.matches()) {
                rows.add(new Capability(m.group(1), m.group(2),
                        Arrays.stream(m.group(3).split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList(),
                        m.group(4)));
            }
        }
        return rows;
    }

    /** Resolves IDs and phase:Pn references to register rows; unknown references are errors. */
    static List<RequirementRow> resolve(List<String> cited, List<RequirementRow> register, List<String> errors) {
        List<RequirementRow> rows = new ArrayList<>();
        for (String ref : cited) {
            List<RequirementRow> matched = ref.startsWith("phase:")
                    ? register.stream().filter(r -> r.phase().equals(ref.substring(6))).toList()
                    : register.stream().filter(r -> r.id().equals(ref)).toList();
            if (matched.isEmpty()) {
                errors.add("unknown register reference " + ref);
            }
            rows.addAll(matched);
        }
        return rows;
    }

    static List<String> violations(String readme, List<RequirementRow> register, boolean loadReportExists) {
        List<String> errors = new ArrayList<>();
        List<Capability> capabilities = capabilities(readme);
        if (capabilities.isEmpty()) {
            errors.add("no capability table");
        }
        Set<String> citedByPlanned = new HashSet<>();
        for (Capability c : capabilities) {
            List<RequirementRow> rows = resolve(c.cited(), register, errors);
            boolean allImplemented = !rows.isEmpty() && rows.stream().allMatch(RequirementRow::isImplemented);
            switch (c.label()) {
                case "Implemented":
                    if (!allImplemented) {
                        errors.add(c.name() + ": Implemented but not every cited row is IMPLEMENTED");
                    }
                    break;
                case "Measured (locally)":
                    if (!allImplemented) {
                        errors.add(c.name() + ": Measured but not every cited row is IMPLEMENTED");
                    }
                    if (!c.evidence().contains(LOAD_REPORT) || !loadReportExists) {
                        errors.add(c.name() + ": Measured without the load report");
                    }
                    break;
                case "Planned":
                    if (rows.stream().noneMatch(r -> r.status().equals("PLANNED"))) {
                        errors.add(c.name() + ": Planned but nothing it cites is PLANNED");
                    }
                    rows.forEach(r -> citedByPlanned.add(r.id()));
                    break;
                default:
                    if (c.cited().isEmpty() || !c.cited().stream().allMatch(id -> id.startsWith("NG-"))) {
                        errors.add(c.name() + ": Excluded must cite only NG- rows");
                    }
            }
        }
        register.stream().filter(r -> r.status().equals("PLANNED")).map(RequirementRow::id)
                .filter(id -> !citedByPlanned.contains(id))
                .forEach(id -> errors.add(id + " is PLANNED but no Planned capability cites it"));
        if (!readme.contains("**Not production-ready.**")) {
            errors.add("missing the Not production-ready statement");
        }
        Matcher claim = Pattern.compile("(?i)production[- ]ready").matcher(readme);
        while (claim.find()) {
            String before = readme.substring(Math.max(0, claim.start() - 4), claim.start());
            if (!before.equalsIgnoreCase("not ")) {
                errors.add("claims readiness at offset " + claim.start());
            }
        }
        return errors;
    }

    @Test
    @Tag("AC-18")
    @Tag("PROC-09")
    void AC18_PROC09_theReadmeLabelsAgreeWithTheRegisterAndClaimNoReadiness() throws Exception {
        Path root = RepoPaths.repoRoot();
        List<RequirementRow> register = SpecRegister.parse(Files.readString(root.resolve(UMBRELLA))).rows();
        String readme = Files.readString(root.resolve("platform/README.md"));
        assertThat(violations(readme, register, Files.exists(root.resolve(LOAD_REPORT)))).isEmpty();
        assertThat(capabilities(readme)).extracting(Capability::label).contains("Implemented", "Planned", "Excluded");
    }

    @Test
    @Tag("AC-18")
    void AC18_theLabelParserRejectsEachKindOfFalseLabel() {
        List<RequirementRow> register = List.of(
                new RequirementRow("FR-01", "P1", "q", "1", "T", "IMPLEMENTED"),
                new RequirementRow("NFR-02", "P5a", "q", "14", "T", "PLANNED"),
                new RequirementRow("NG-01", "P2a", "q", "8.3", "T", "IMPLEMENTED"));
        String ok = "**Not production-ready.**\n"
                + "| Base | Implemented | phase:P1 | gate |\n"
                + "| Speed | Planned | NFR-02 | - |\n"
                + "| Crawl | Excluded | NG-01 | - |\n";
        assertThat(violations(ok, register, false)).isEmpty();

        assertThat(violations(ok.replace("| Speed | Planned |", "| Speed | Implemented |"), register, false))
                .anyMatch(e -> e.contains("Implemented but not every cited row"))
                .anyMatch(e -> e.contains("NFR-02 is PLANNED but no Planned capability"));
        assertThat(violations(ok.replace("| Speed | Planned | NFR-02 | - |",
                "| Speed | Measured (locally) | FR-01 | - |"), register, true))
                .anyMatch(e -> e.contains("Measured without the load report"));
        assertThat(violations(ok.replace("| Base | Implemented |", "| Base | Planned |"), register, false))
                .anyMatch(e -> e.contains("Planned but nothing it cites is PLANNED"));
        assertThat(violations(ok.replace("NG-01 | - |", "FR-01 | - |"), register, false))
                .anyMatch(e -> e.contains("Excluded must cite only NG- rows"));
        assertThat(violations(ok.replace("phase:P1", "phase:P9"), register, false))
                .anyMatch(e -> e.contains("unknown register reference phase:P9"));
        assertThat(violations(ok + "It is production-ready.\n", register, false))
                .anyMatch(e -> e.startsWith("claims readiness"));
        assertThat(violations(ok.replace("**Not production-ready.**\n", ""), register, false))
                .anyMatch(e -> e.contains("missing the Not production-ready statement"));
    }
}
