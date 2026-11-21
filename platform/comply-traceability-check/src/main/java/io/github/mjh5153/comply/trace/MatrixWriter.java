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
        StringBuilder md = new StringBuilder("# Traceability matrix\n\n");
        if (!result.freshnessChecked()) {
            md.append("> report freshness unchecked: no build start was supplied, so every report counts.\n\n");
        }
        md.append("| ID | Phase | Source quote | Spec § | Verification | Status | State | Tests | Code |\n")
                .append("|---|---|---|---|---|---|---|---|---|\n");
        StringBuilder json = new StringBuilder("{\n  \"freshnessChecked\": ")
                .append(result.freshnessChecked()).append(",\n  \"errors\": ")
                .append(array(result.errors())).append(",\n  \"rows\": [\n");
        int i = 0;
        for (Traceability.Entry e : result.entries().values()) {
            RequirementRow r = e.row();
            String tests = e.testOutcomes().entrySet().stream()
                    .map(t -> cell(t.getKey()) + ": " + t.getValue()).collect(Collectors.joining("<br>"));
            md.append("| ").append(r.id()).append(" | ").append(r.phase()).append(" | ")
                    .append(cell(truncate(r.quote()))).append(" | ").append(cell(r.specSections()))
                    .append(" | ").append(cell(r.verification())).append(" | ").append(cell(r.status()))
                    .append(" | ").append(e.state()).append(" | ").append(tests).append(" | ")
                    .append(e.codeLocations().stream().map(MatrixWriter::cell).collect(Collectors.joining("<br>")))
                    .append(" |\n");
            String testJson = e.testOutcomes().entrySet().stream()
                    .map(t -> "{\"test\": \"" + esc(t.getKey()) + "\", \"outcome\": \"" + t.getValue() + "\"}")
                    .collect(Collectors.joining(", ", "[", "]"));
            json.append("    {\"id\": \"").append(esc(r.id())).append("\", \"phase\": \"").append(esc(r.phase()))
                    .append("\", \"quote\": \"").append(esc(r.quote())).append("\", \"spec\": \"")
                    .append(esc(r.specSections())).append("\", \"verification\": \"").append(esc(r.verification()))
                    .append("\", \"status\": \"").append(esc(r.status())).append("\", \"state\": \"")
                    .append(e.state()).append("\", \"tests\": ").append(testJson)
                    .append(", \"code\": ").append(array(e.codeLocations())).append("}")
                    .append(++i < result.entries().size() ? ",\n" : "\n");
        }
        json.append("  ]\n}\n");
        if (!result.errors().isEmpty()) {
            md.append("\n## Errors\n\n");
            result.errors().forEach(err -> md.append("- ").append(err).append("\n"));
        }
        Files.writeString(outDir.resolve("matrix.md"), md);
        Files.writeString(outDir.resolve("matrix.json"), json);
    }

    private static String truncate(String quote) {
        return quote.length() <= 80 ? quote : quote.substring(0, 77) + "...";
    }

    private static String cell(String text) {
        return text.replace("|", "\\|");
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
