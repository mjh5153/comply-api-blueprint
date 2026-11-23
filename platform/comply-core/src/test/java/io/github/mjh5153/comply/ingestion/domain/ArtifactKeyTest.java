package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-15"})
class ArtifactKeyTest {

    @Test
    @Tag("ING-15")
    void ING15_theKeyIsAuthoritySourceAndContentHashAndNeverTheRetrievalTime() {
        ContentHash hash = ContentHash.of("<part>164</part>".getBytes(StandardCharsets.UTF_8));
        String hex = hash.value().substring("sha256:".length());
        ArtifactKey key = new ArtifactKey("ecfr", SourceId.of("ecfr-title45-hipaa"), hash);

        assertThat(key.artifactName()).isEqualTo("ecfr/ecfr-title45-hipaa/" + hex + "/artifact");
        assertThat(key.manifestName()).isEqualTo("ecfr/ecfr-title45-hipaa/" + hex + "/manifest.json");
        assertThat(new ArtifactKey("ecfr", SourceId.of("ecfr-title45-hipaa"), hash)).isEqualTo(key);
        ArtifactKey other = new ArtifactKey("ecfr", SourceId.of("ecfr-title45-hipaa"),
                ContentHash.of("<part>160</part>".getBytes(StandardCharsets.UTF_8)));
        assertThat(other.artifactName()).isNotEqualTo(key.artifactName());

        for (String bad : new String[] {"", "ECFR", "ec/fr", "..", "ecfr "}) {
            assertThatThrownBy(() -> new ArtifactKey(bad, SourceId.of("ecfr-title45-hipaa"), hash)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
