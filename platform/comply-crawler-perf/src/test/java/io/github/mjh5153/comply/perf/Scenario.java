package io.github.mjh5153.comply.perf;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** One scenario file from src/test/resources/scenarios; a bad file fails before any timing starts. */
public record Scenario(String name, int sources, double ecfrShare, int sourcesPerHost, int maxRequestsPerMinute,
        double changedShare, boolean cold, Faults faults, Integer bigArtifactMiB, Integer oversizeArtifactMiB,
        List<Integer> ramp, int capSeconds, Targets targets, boolean report) {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public record Faults(double slowShare, double rateLimitedShare, double serverErrorShare, double hangShare,
            int offAllowRedirects) {
        public static final Faults NONE = new Faults(0, 0, 0, 0, 0);
    }

    public record Targets(Integer runSeconds, Integer rssMiB) {
        public static final Targets NONE = new Targets(null, null);
    }

    public Scenario {
        if (name == null || !name.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("scenario name must be lower-case kebab: " + name);
        }
        if (sources < 1 || sourcesPerHost < 1 || capSeconds < 1) {
            throw new IllegalArgumentException(name + ": sources, sourcesPerHost and capSeconds must be positive");
        }
        if (maxRequestsPerMinute < 1 || maxRequestsPerMinute > 60) {
            throw new IllegalArgumentException(name + ": maxRequestsPerMinute must be 1..60 (registry rule)");
        }
        if (ecfrShare < 0 || ecfrShare > 1 || changedShare < 0 || changedShare > 1) {
            throw new IllegalArgumentException(name + ": shares must be between 0 and 1");
        }
        faults = faults == null ? Faults.NONE : faults;
        targets = targets == null ? Targets.NONE : targets;
        ramp = ramp == null ? List.of() : List.copyOf(ramp);
    }

    public static Scenario load(String name) {
        try (InputStream in = Scenario.class.getResourceAsStream("/scenarios/" + name + ".yaml")) {
            if (in == null) {
                throw new IllegalArgumentException("no scenario file scenarios/" + name + ".yaml");
            }
            Scenario scenario = YAML.readValue(in, Scenario.class);
            if (!scenario.name().equals(name)) {
                throw new IllegalArgumentException("scenarios/" + name + ".yaml declares name " + scenario.name());
            }
            return scenario;
        } catch (IOException e) {
            throw new IllegalArgumentException("invalid scenario " + name + ": " + e.getMessage(), e);
        }
    }

    public Scenario withSources(int n) {
        return new Scenario(name, n, ecfrShare, sourcesPerHost, maxRequestsPerMinute, changedShare, cold, faults,
                bigArtifactMiB, oversizeArtifactMiB, ramp, capSeconds, targets, report);
    }
}
