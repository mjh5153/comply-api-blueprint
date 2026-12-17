package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a scenario into source files the real SourceRegistryLoader accepts. The templates are the production
 * registry files (on the classpath from comply-ingestion), with the host, URIs, rate and source id rewritten, so the
 * synthetic sources stay in step with the real ones. Hosts are under the reserved .invalid domain (PERF-07).
 */
public final class RegistryGenerator {
    static final String ECFR_TEMPLATE = "sources/ecfr-title45-hipaa.yaml";
    static final String OSCAL_TEMPLATE = "sources/nist-sp-800-53-r5-oscal.yaml";

    private RegistryGenerator() {
    }

    public static List<SyntheticSource> sources(Scenario scenario, String runTag) {
        if (!runTag.matches("[a-z0-9]+")) {
            throw new IllegalArgumentException("run tag must be lower-case alphanumeric");
        }
        int ecfr = (int) Math.round(scenario.sources() * scenario.ecfrShare());
        List<SyntheticSource> out = new ArrayList<>();
        for (int i = 0; i < scenario.sources(); i++) {
            SourceKind kind = i < ecfr ? SourceKind.ECFR : SourceKind.OSCAL;
            String host = String.format("src-%03d.perf.invalid", i / scenario.sourcesPerHost());
            String id = String.format("perf-%s-%s-%04d", runTag, kind.name().toLowerCase(), i);
            out.add(new SyntheticSource(id, kind, host, i));
        }
        return List.copyOf(out);
    }

    public static Map<String, String> files(List<SyntheticSource> sources, int maxRequestsPerMinute) {
        String ecfr = classpath(ECFR_TEMPLATE);
        String oscal = classpath(OSCAL_TEMPLATE);
        Map<String, String> files = new LinkedHashMap<>();
        for (SyntheticSource s : sources) {
            String yaml = (s.kind() == SourceKind.ECFR ? ecfr : oscal)
                    .replace("www.ecfr.gov", s.host())
                    .replace("raw.githubusercontent.com", s.host())
                    .replaceFirst("(?m)^sourceId: .*$", "sourceId: " + s.sourceId())
                    .replaceFirst("(?m)^maxRequestsPerMinute: .*$", "maxRequestsPerMinute: " + maxRequestsPerMinute);
            if (yaml.contains("ecfr.gov") || yaml.contains("githubusercontent")) {
                throw new IllegalStateException("template still names a real host: " + s.sourceId());
            }
            files.put(s.sourceId() + ".yaml", yaml);
        }
        return files;
    }

    static String classpath(String path) {
        try (InputStream in = RegistryGenerator.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing template " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
