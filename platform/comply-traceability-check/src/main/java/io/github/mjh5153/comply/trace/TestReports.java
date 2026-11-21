package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Reads Surefire and Failsafe XML reports; key = className#method (parameter suffixes stripped). */
public final class TestReports {
    public enum Outcome { PASSED, FAILED, SKIPPED }

    private TestReports() {
    }

    public static Map<String, Outcome> read(Path platformRoot) throws Exception {
        return read(platformRoot, null);
    }

    /** Reads reports; when buildStart is given, reports older than it (second precision) are ignored. */
    public static Map<String, Outcome> read(Path platformRoot, Instant buildStart) throws Exception {
        Map<String, Outcome> outcomes = new HashMap<>();
        try (Stream<Path> files = Files.walk(platformRoot)) {
            for (Path file : files.filter(p -> isReport(p, buildStart)).toList()) {
                readFile(file, outcomes);
            }
        }
        return outcomes;
    }

    static boolean isReport(Path file, Instant buildStart) {
        String path = file.toString();
        if (!file.getFileName().toString().matches("TEST-.*\\.xml") || path.contains("/fixtures/")
                || !(path.contains("/target/surefire-reports/") || path.contains("/target/failsafe-reports/"))) {
            return false;
        }
        if (buildStart == null) {
            return true;
        }
        try {
            Instant modified = Files.getLastModifiedTime(file).toInstant().truncatedTo(ChronoUnit.SECONDS);
            return !modified.isBefore(buildStart.truncatedTo(ChronoUnit.SECONDS));
        } catch (IOException e) {
            return false;
        }
    }

    private static void readFile(Path file, Map<String, Outcome> outcomes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = factory.newDocumentBuilder().parse(file.toFile());
        NodeList cases = doc.getElementsByTagName("testcase");
        for (int i = 0; i < cases.getLength(); i++) {
            Element tc = (Element) cases.item(i);
            String name = tc.getAttribute("name").replaceAll("[(\\[].*$", "");
            String key = tc.getAttribute("classname") + "#" + name;
            Outcome outcome = tc.getElementsByTagName("failure").getLength() > 0
                    || tc.getElementsByTagName("error").getLength() > 0 ? Outcome.FAILED
                    : tc.getElementsByTagName("skipped").getLength() > 0 ? Outcome.SKIPPED : Outcome.PASSED;
            outcomes.merge(key, outcome, (a, b) -> a == Outcome.FAILED || b == Outcome.FAILED ? Outcome.FAILED
                    : a == Outcome.SKIPPED || b == Outcome.SKIPPED ? Outcome.SKIPPED : Outcome.PASSED);
        }
    }
}
