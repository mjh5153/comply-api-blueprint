package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds @Implements annotations and "implements:" comments; returns ID -> [path:line]. */
public final class CodeScanner {
    private static final Pattern ANNOTATION = Pattern.compile("@Implements\\(\\s*\\{?([^)}]*)\\}?\\s*\\)");
    private static final Pattern ANNOTATION_START = Pattern.compile("@Implements\\(");
    /** An annotation that has not closed after this many lines is reported, never dropped. */
    private static final int MAX_ANNOTATION_LINES = 20;
    private static final Pattern COMMENT = Pattern.compile("(?:--|#|<!--)\\s*implements:\\s*"
                    + "([A-Z][A-Z0-9]*(?:-[A-Z0-9]+)*(?:\\s*,\\s*[A-Z][A-Z0-9]*(?:-[A-Z0-9]+)*)*)");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]+)\"");
    private static final Set<String> COMMENT_EXTENSIONS = Set.of(".sql", ".tf", ".yaml", ".yml", ".toml", ".xml");
    private static final List<String> ROOTS = List.of("platform", "infra", ".gitleaks.toml", ".github/workflows");

    private CodeScanner() {
    }

    public static Map<String, List<String>> scan(Path repoRoot) throws IOException {
        Map<String, List<String>> locations = new TreeMap<>();
        for (String rootName : ROOTS) {
            Path root = repoRoot.resolve(rootName);
            if (!Files.exists(root)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(Files::isRegularFile).filter(f -> eligible(repoRoot, f)).sorted().toList()) {
                    scanFile(repoRoot, file, locations);
                }
            }
        }
        return locations;
    }

    private static boolean eligible(Path repoRoot, Path file) {
        String path = "/" + repoRoot.relativize(file).toString().replace(java.io.File.separatorChar, '/');
        if (path.contains("/target/") || path.contains("/.terraform/") || path.contains("/fixtures/")) {
            return false;
        }
        return path.endsWith(".java") || COMMENT_EXTENSIONS.stream().anyMatch(path::endsWith);
    }

    private static void scanFile(Path repoRoot, Path file, Map<String, List<String>> locations) throws IOException {
        List<String> lines;
        try {
            lines = Files.readAllLines(file);
        } catch (MalformedInputException e) {
            return;
        }
        String relative = repoRoot.relativize(file).toString();
        boolean java = relative.endsWith(".java");
        for (int i = 0; i < lines.size(); i++) {
            List<String> ids = new ArrayList<>();
            if (java) {
                String text = lines.get(i);
                if (ANNOTATION_START.matcher(text).find() && !ANNOTATION.matcher(text).find()) {
                    text = joinOpenAnnotation(relative, lines, i);
                }
                Matcher a = ANNOTATION.matcher(text);
                while (a.find()) {
                    Matcher q = QUOTED.matcher(a.group(1));
                    while (q.find()) {
                        ids.add(q.group(1).strip());
                    }
                }
            } else {
                Matcher c = COMMENT.matcher(lines.get(i));
                if (c.find()) {
                    for (String id : c.group(1).split(",")) {
                        if (!id.isBlank()) {
                            ids.add(id.strip());
                        }
                    }
                }
            }
            for (String id : ids) {
                locations.computeIfAbsent(id, k -> new ArrayList<>()).add(relative + ":" + (i + 1));
            }
        }
    }

    /** Joins the lines of an annotation that opens on line {@code start} until it closes; fails if it never does. */
    private static String joinOpenAnnotation(String relative, List<String> lines, int start) {
        StringBuilder joined = new StringBuilder(lines.get(start));
        int last = Math.min(lines.size(), start + MAX_ANNOTATION_LINES);
        for (int j = start + 1; j < last; j++) {
            joined.append(' ').append(lines.get(j));
            if (ANNOTATION.matcher(joined).find()) {
                return joined.toString();
            }
        }
        throw new IllegalStateException(relative + ":" + (start + 1)
                + ": annotation does not close within " + MAX_ANNOTATION_LINES + " lines");
    }
}
