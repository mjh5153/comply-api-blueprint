package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-18", "CUR-01", "DEC-CRED"})
class RepositoryHygieneTest {

    /** key containing password/passwd/secret assigned (= or :) to a value, optionally in a comment. */
    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)^\\s*[#;!]?\\s*(?:export\\s+)?[\\w.\\-]*(?:password|passwd|secret)[\\w.\\-]*\\s*[=:]\\s*(\\S+)");
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "(?i)^([\"'`]?)(\\$\\{[^}]+}|<[^>]+>|your[-_a-z]*|changeme|\\*+|\\.\\.\\.)\\1[,;]?$");
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            ".properties", ".yml", ".yaml", ".md", ".env", ".toml", ".tf", ".tfvars", ".xml", ".json",
            ".sh", ".txt", ".conf", ".ini", ".sql");

    @Test
    @Tag("SEC-18")
    @Tag("CUR-01")
    @Tag("DEC-CRED")
    @Tag("GCP-08")
    @Tag("TF-03")
    void SEC18_CUR01_DECCRED_GCP08_TF03_noPlaintextPasswordLiteralsInTrackedConfigOrDocs() throws Exception {
        Path root = RepoPaths.repoRoot();
        Set<String> allowed = allowList();
        List<String> findings = new ArrayList<>();
        for (String file : candidateFiles(root)) {
            Path path = root.resolve(file);
            if (!Files.isRegularFile(path) || Files.size(path) > 1_000_000) {
                continue;
            }
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                Matcher m = ASSIGNMENT.matcher(lines.get(i));
                if (m.find() && !PLACEHOLDER.matcher(m.group(1)).matches()) {
                    String fingerprint = file + ":" + (i + 1) + ":" + sha256Prefix(m.group(1));
                    if (!allowed.contains(fingerprint)) {
                        findings.add(fingerprint + " (length " + m.group(1).length() + ")");
                    }
                }
            }
        }
        assertThat(findings).as("password-like literals (value never printed; path:line:sha256prefix)").isEmpty();
    }

    private static List<String> candidateFiles(Path root) throws Exception {
        String tracked = Git.run(root, "ls-files");
        String untracked = Git.run(root, "ls-files", "--others", "--exclude-standard");
        return (tracked + "\n" + untracked).lines()
                .filter(f -> !f.isBlank())
                .filter(f -> TEXT_EXTENSIONS.stream().anyMatch(f::endsWith) || f.endsWith(".env"))
                // plans/specs hold reviewed code snippets (human decision 2026-11-08); gitleaks still scans them
                .filter(f -> !f.startsWith("docs/source/")
                        && !f.startsWith("docs/superpowers/plans/")
                        && !f.startsWith("docs/superpowers/specs/"))
                .distinct()
                .collect(Collectors.toList());
    }

    private static Set<String> allowList() throws Exception {
        try (var in = RepositoryHygieneTest.class.getResourceAsStream("/hygiene-allowlist.txt")) {
            Objects.requireNonNull(in, "hygiene-allowlist.txt missing from test resources");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(l -> l.replaceAll("#.*$", "").strip())
                    .filter(l -> !l.isEmpty())
                    .collect(Collectors.toSet());
        }
    }

    private static String sha256Prefix(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest).substring(0, 12);
    }
}
