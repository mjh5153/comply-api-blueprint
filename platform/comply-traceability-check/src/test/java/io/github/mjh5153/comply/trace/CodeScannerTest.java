package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CodeScannerTest {

    /** Built in two pieces so the repository scan does not mistake this test's text for real code. */
    private static final String OPEN = "@" + "Implements(";

    @TempDir
    Path dir;

    private void write(String relative, String content) throws Exception {
        Path file = dir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_codeScannerReadsAnAnnotationThatSpansSeveralLinesAtItsFirstLine() throws Exception {
        write("platform/m/src/main/java/Multi.java", "package p;\n\n" + OPEN + "{\"AAA-01\", \"BBB-02\",\n"
                + "        \"CCC-03\",\n        \"DDD-04\"})\nclass Multi {}\n");
        write("platform/m/src/main/java/Single.java", OPEN + "{\"EEE-05\"})\nclass Single {}\n");

        Map<String, List<String>> found = CodeScanner.scan(dir);

        String multi = "platform/m/src/main/java/Multi.java:3";
        assertThat(found).containsOnlyKeys("AAA-01", "BBB-02", "CCC-03", "DDD-04", "EEE-05");
        assertThat(found.get("AAA-01")).containsExactly(multi);
        assertThat(found.get("BBB-02")).containsExactly(multi);
        assertThat(found.get("CCC-03")).containsExactly(multi);
        assertThat(found.get("DDD-04")).containsExactly(multi);
        assertThat(found.get("EEE-05")).containsExactly("platform/m/src/main/java/Single.java:1");
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_codeScannerReadsMultiLineAnnotationsInTestSourcesToo() throws Exception {
        write("platform/m/src/test/java/MultiTest.java",
                OPEN + "{\"ING-06\", \"ING-07\",\n        \"SEC-14\", \"NG-01\"})\nclass MultiTest {}\n");

        assertThat(CodeScanner.scan(dir)).containsOnlyKeys("ING-06", "ING-07", "SEC-14", "NG-01");
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_codeScannerFailsLoudlyWithFileAndLineWhenAnAnnotationNeverCloses() throws Exception {
        StringBuilder content = new StringBuilder("package p;\n" + OPEN + "{\"AAA-01\",\n");
        for (int i = 0; i < 30; i++) {
            content.append("        \"BBB-").append(i).append("\",\n");
        }
        write("platform/m/src/main/java/Open.java", content.toString());

        assertThatThrownBy(() -> CodeScanner.scan(dir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("platform/m/src/main/java/Open.java:2");
    }
}
