package io.github.mjh5153.comply.runtime.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.RetentionRun;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** A retention duration that is set but unusable stops startup, naming the full key and never the value (DATA-27). */
@Implements({"DATA-27"})
class LifecycleConfigurationTest {
    private static final String P = "comply.disposition.policy.";
    private static final String BACKUP = "comply.disposition.backup-retention";
    private static final String SECRET_LOOKING = "not-a-duration-4f9c1e";

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(LifecycleConfiguration.class)
                .withBean(SimpleMeterRegistry.class)
                .withBean(TenantRefHasher.class,
                        () -> TenantRefHasher.fromConfiguredKey("test-tenant-ref-key-0123456789abcdef0123456789"));
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    @Test
    @Tag("DATA-27")
    void DATA27_aBadPolicyOrBackupRetentionRefusesToStartNamingTheKeyOnly() {
        for (String key : List.of(P + "pol-outbox", P + "pol-ops-attempt", P + "pol-tenant-result", BACKUP)) {
            for (String bad : List.of(SECRET_LOOKING, "PT0S", "-P1D")) {
                runner().withPropertyValues(key + "=" + bad).run(context -> {
                    assertThat(context).hasFailed();
                    Throwable root = rootCause(context.getStartupFailure());
                    assertThat(root).isInstanceOf(IllegalStateException.class);
                    assertThat(root.getMessage()).contains(key).doesNotContain(bad);
                });
            }
        }
    }

    @Test
    @Tag("DATA-27")
    void DATA27_blankAndValidDurationsStart() {
        runner().withPropertyValues(P + "pol-outbox=", BACKUP + "=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RetentionRun.class);
        });
        runner().withPropertyValues(P + "pol-outbox=P30D", P + "pol-ops-attempt=PT36H",
                P + "pol-tenant-result=P400D", BACKUP + "=P35D").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RetentionRun.class);
                });
    }
}
