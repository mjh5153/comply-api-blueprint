package io.github.mjh5153.comply.trace;

import java.nio.file.Path;

public final class RepoPaths {
    private RepoPaths() {
    }

    public static Path repoRoot() {
        String configured = System.getProperty("comply.repo.root");
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException(
                    "system property comply.repo.root is not set (configured in comply-traceability-check/pom.xml)");
        }
        return Path.of(configured).toAbsolutePath().normalize();
    }

    public static Path platformRoot() {
        return repoRoot().resolve("platform");
    }
}
