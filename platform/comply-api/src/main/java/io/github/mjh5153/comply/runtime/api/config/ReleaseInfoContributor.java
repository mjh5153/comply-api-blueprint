package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationInitializer;
import org.springframework.stereotype.Component;

/**
 * Binds the running image to its applied schema version (TF-05). Parser/rule/prompt versions join in later phases.
 *
 * <p>The version is read once, when this bean is created. Taking {@link FlywayMigrationInitializer} as a constructor
 * argument guarantees migration has finished first. Flyway's own DataSource uses the migrator credentials and is not
 * pooled, so asking it per request would open an unbounded number of migrator connections (ARCH-21, NFR-08).
 */
@Component
@Implements({"TF-05"})
public class ReleaseInfoContributor implements InfoContributor {
    private final String schemaVersion;

    public ReleaseInfoContributor(Flyway flyway, FlywayMigrationInitializer migrated) {
        var current = flyway.info().current();
        this.schemaVersion = current == null ? "none" : current.getVersion().getVersion();
    }

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("comply", Map.of("schemaVersion", schemaVersion));
    }
}
