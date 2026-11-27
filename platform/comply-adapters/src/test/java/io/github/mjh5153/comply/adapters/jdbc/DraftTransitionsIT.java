package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"INV-01", "FR-07", "AC-05", "NORM-13"})
class DraftTransitionsIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);

    static JdbcClient as(String role) {
        return JdbcClient.create(DB.loginAs(role).dataSource());
    }

    @Test
    @Tag("INV-01")
    @Tag("FR-07")
    @Tag("AC-05")
    void INV01_FR07_AC05_theDatabaseRefusesIllegalDraftTransitionsForEveryRole() {
        UUID draft = SEEDS.nistDraft().draftId();             // DRAFT_PARSED
        for (String role : List.of("api_rw", "publisher", "ingestion_rw")) {
            assertThatThrownBy(() -> as(role).sql(
                    "UPDATE comply.catalog_draft SET state = 'HUMAN_APPROVED', version = version + 1 WHERE draft_id = :id")
                    .param("id", draft).update())
                    .rootCause().hasMessageContaining("catalog_draft transition not allowed");
            assertThatThrownBy(() -> as(role).sql(
                    "UPDATE comply.catalog_draft SET state = 'PUBLISHED', version = version + 1 WHERE draft_id = :id")
                    .param("id", draft).update())
                    .rootCause().hasMessageContaining("catalog_draft transition not allowed");
        }
        assertThat(as("api_rw").sql("UPDATE comply.catalog_draft SET state = 'VALIDATED', version = version + 1 "
                + "WHERE draft_id = :id").param("id", draft).update()).isEqualTo(1);
        assertThatThrownBy(() -> as("api_rw").sql(
                "UPDATE comply.catalog_draft SET state = 'DRAFT_PARSED', version = version + 1 WHERE draft_id = :id")
                .param("id", draft).update())
                .rootCause().hasMessageContaining("catalog_draft transition not allowed");
    }

    @Test
    @Tag("AC-05")
    @Tag("NORM-13")
    void AC05_NORM13_aDraftCannotBecomePublishedWithoutACatalogVersion() {
        UUID draft = SEEDS.nistDraft().draftId();
        SEEDS.approve(draft, "reviewer-1");                    // HUMAN_APPROVED via VALIDATED
        assertThatThrownBy(() -> as("publisher").sql(
                "UPDATE comply.catalog_draft SET state = 'PUBLISHED', version = version + 1 WHERE draft_id = :id")
                .param("id", draft).update())
                .rootCause().hasMessageContaining("catalog_draft has no catalog version");
    }
}
