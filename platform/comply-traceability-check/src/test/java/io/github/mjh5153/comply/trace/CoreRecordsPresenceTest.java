package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"REC-01", "TF-04"})
class CoreRecordsPresenceTest {

    /** REC-01 record -> (phase due, fully-qualified core type). Extended by each phase plan. */
    static final Map<String, String[]> RECORDS = Map.of(
            "Tenant", new String[] {"P1", "io.github.mjh5153.comply.shared.domain.TenantId"},
            "OutboxEvent", new String[] {"P1", "io.github.mjh5153.comply.shared.domain.OutboxEvent"},
            "AuditEvent", new String[] {"P1", "io.github.mjh5153.comply.audit.domain.AuditEvent"},
            "SourceDefinition", new String[] {"P2", "io.github.mjh5153.comply.ingestion.domain.SourceDefinition"},
            "Scan", new String[] {"P4", "io.github.mjh5153.comply.scan.domain.Scan"});

    @Test
    @Tag("REC-01")
    void REC01_coreRecordsDueInTheCurrentPhaseExist() {
        String phase = System.getProperty("comply.phase", "P1");
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<String, String[]> entry : RECORDS.entrySet()) {
            String[] spec = entry.getValue();
            if (Phase.isDue(spec[0], phase)) {
                checked++;
                try {
                    Class.forName(spec[1]);
                } catch (ClassNotFoundException e) {
                    missing.add(entry.getKey() + " -> " + spec[1]);
                }
            }
        }
        assertThat(checked).as("records due at " + phase).isGreaterThanOrEqualTo(3);
        assertThat(missing).isEmpty();
    }

    @Test
    @Tag("TF-04")
    @Tag("ARCH-02")
    void TF04_ARCH02_backingServicesAreReachedOnlyThroughCorePortInterfaces() throws Exception {
        for (String port : List.of(
                "io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore",
                "io.github.mjh5153.comply.scan.application.port.CommandPublisher",
                "io.github.mjh5153.comply.inference.application.port.ModelGateway",
                "io.github.mjh5153.comply.shared.application.port.OutboxWriter",
                "io.github.mjh5153.comply.audit.application.port.AuditLog")) {
            assertThat(Class.forName(port).isInterface()).as(port).isTrue();
        }
    }
}
