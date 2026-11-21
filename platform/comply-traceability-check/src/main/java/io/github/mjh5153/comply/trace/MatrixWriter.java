package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

public final class MatrixWriter {
    private MatrixWriter() {
    }

    public static void write(Traceability.Result result, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        StringBuilder md = new StringBuilder("# Traceability matrix\n\n")
                .append("| ID | Phase | Spec § | Verification | Status | State | Tests | Code |\n")
                .append("|---|---|---|---|---|---|---|---|\n");
        StringBuilder json = new StringBuilder("{\n  \"errors\": ")
                .append(array(result.errors())).append(",\n  \"rows\": [\n");
        int i = 0;
        for (Traceability.Entry e : result.entries().values()) {
            RequirementRow r = e.row();
            md.append("| ").append(r.id()).append(" | ").append(r.phase()).append(" | ").append(r.specSections())
                    .append(" | ").append(r.verification()).append(" | ").append(r.status()).append(" | ")
                    .append(e.state()).append(" | ").append(String.join("<br>", e.tests())).append(" | ")
                    .append(String.join("<br>", e.codeLocations())).append(" |\n");
            json.append("    {\"id\": \"").append(esc(r.id())).append("\", \"phase\": \"").append(esc(r.phase()))
                    .append("\", \"quote\": \"").append(esc(r.quote())).append("\", \"spec\": \"")
                    .append(esc(r.specSections())).append("\", \"verification\": \"").append(esc(r.verification()))
                    .append("\", \"status\": \"").append(esc(r.status())).append("\", \"state\": \"")
                    .append(e.state()).append("\", \"tests\": ").append(array(e.tests()))
                    .append(", \"code\": ").append(array(e.codeLocations())).append("}")
                    .append(++i < result.entries().size() ? ",\n" : "\n");
        }
        json.append("  ]\n}\n");
        Files.writeString(outDir.resolve("matrix.md"), md);
        Files.writeString(outDir.resolve("matrix.json"), json);
    }

    private static String array(List<String> values) {
        return values.stream().map(v -> "\"" + esc(v) + "\"").collect(Collectors.joining(", ", "[", "]"));
    }

    private static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }
}
