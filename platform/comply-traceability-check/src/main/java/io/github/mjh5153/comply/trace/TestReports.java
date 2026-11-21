package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        Map<String, Outcome> outcomes = new HashMap<>();
        try (Stream<Path> files = Files.walk(platformRoot)) {
            for (Path file : files
                    .filter(p -> p.getFileName().toString().matches("TEST-.*\\.xml"))
                    .filter(p -> p.toString().contains("/target/surefire-reports/")
                            || p.toString().contains("/target/failsafe-reports/"))
                    .toList()) {
                readFile(file, outcomes);
            }
        }
        return outcomes;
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

    static boolean exists(Path dir) throws IOException {
        return Files.isDirectory(dir);
    }
}
