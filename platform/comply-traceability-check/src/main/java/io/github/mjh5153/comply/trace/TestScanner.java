package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds JUnit test methods in src/test/java by source scanning (no class loading). */
public final class TestScanner {
    private static final Pattern METHOD = Pattern.compile(
            "((?:[ \\t]*@[\\w.]+(?:\\((?:[^()]|\\([^()]*\\))*\\))?\\s*)+)"
                    + "(?:public\\s+|protected\\s+)?(?:static\\s+)?void\\s+(\\w+)\\s*\\(");
    private static final Pattern TEST_ANNOTATION = Pattern.compile(
            "@(?:org\\.junit\\.jupiter\\.api\\.|org\\.junit\\.jupiter\\.params\\.)?(Test|ParameterizedTest|RepeatedTest)\\b");
    private static final Pattern TAG = Pattern.compile("@Tag\\(\"([^\"]+)\"\\)");
    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);

    private TestScanner() {
    }

    public static List<TestMethod> scan(Path platformRoot) throws IOException {
        List<TestMethod> result = new ArrayList<>();
        try (Stream<Path> files = Files.walk(platformRoot)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> p.toString().contains("/src/test/java/"))
                    .sorted().toList()) {
                result.addAll(scanFile(platformRoot, file));
            }
        }
        return result;
    }

    static List<TestMethod> scanFile(Path root, Path file) throws IOException {
        String text = Files.readString(file);
        Matcher pkg = PACKAGE.matcher(text);
        String simpleName = file.getFileName().toString().replace(".java", "");
        String className = pkg.find() ? pkg.group(1) + "." + simpleName : simpleName;
        List<TestMethod> methods = new ArrayList<>();
        Matcher m = METHOD.matcher(text);
        while (m.find()) {
            String annotations = m.group(1);
            if (!TEST_ANNOTATION.matcher(annotations).find()) {
                continue;
            }
            Set<String> tags = new LinkedHashSet<>();
            Matcher t = TAG.matcher(annotations);
            while (t.find()) {
                tags.add(t.group(1));
            }
            methods.add(new TestMethod(root.relativize(file).toString(), className, m.group(2), tags));
        }
        return methods;
    }
}
