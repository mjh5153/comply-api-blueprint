package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Text of ADRs, evidence records and plans, for A:/P verification and plan coverage. */
public final class EvidenceIndex {
    private final Path repoRoot;
    private final String evidence;
    private final String plans;

    private EvidenceIndex(Path repoRoot, String evidence, String plans) {
        this.repoRoot = repoRoot;
        this.evidence = evidence;
        this.plans = plans;
    }

    public static EvidenceIndex of(Path repoRoot) throws IOException {
        return new EvidenceIndex(repoRoot,
                concat(repoRoot.resolve("docs/superpowers/evidence")),
                concat(repoRoot.resolve("docs/superpowers/plans")));
    }

    private static String concat(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".md")).sorted().toList()) {
                parts.add(Files.readString(f));
            }
        }
        return String.join("\n", parts);
    }

    private static boolean mentions(String text, String id) {
        return Pattern.compile("(?<![A-Z0-9-])" + Pattern.quote(id) + "(?![A-Z0-9-])").matcher(text).find();
    }

    public boolean adrMentions(String adr, String id) throws IOException {
        Path dir = repoRoot.resolve("docs/adr");
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.getFileName().toString().startsWith(adr + "-")).toList()) {
                if (mentions(Files.readString(f), id)) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean evidenceMentions(String id) {
        return mentions(evidence, id);
    }

    public boolean planMentions(String id) {
        return mentions(plans, id);
    }
}
