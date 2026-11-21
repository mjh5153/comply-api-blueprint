package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

/** Binds the running image to its applied schema version (TF-05). Parser/rule/prompt versions join in later phases. */
@Component
@Implements({"TF-05"})
public class ReleaseInfoContributor implements InfoContributor {
    private final Flyway flyway;

    public ReleaseInfoContributor(Flyway flyway) {
        this.flyway = flyway;
    }

    @Override
    public void contribute(Info.Builder builder) {
        var current = flyway.info().current();
        builder.withDetail("comply", Map.of("schemaVersion", current == null ? "none" : current.getVersion().getVersion()));
    }
}
