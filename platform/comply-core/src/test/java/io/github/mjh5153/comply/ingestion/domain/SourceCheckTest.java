package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-TIME"})
class SourceCheckTest {

    static final SourceId SOURCE = SourceId.of("ecfr-title45-hipaa");
    static final URI URI_164 = URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164");
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));
    static final ContentHash BODY = ContentHash.of("body".getBytes(StandardCharsets.UTF_8));
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-22T08:00:05Z"));

    @Test
    @Tag("DEC-TIME")
    void DECTIME_sourceStatedTimeAndRetrievalTimeAreDifferentTypesInEveryRecord() {
        for (Class<?> type : new Class<?>[] {SourceCheck.class, RetrievalManifest.class}) {
            Map<String, Class<?>> components = Arrays.stream(type.getRecordComponents())
                    .collect(Collectors.toMap(RecordComponent::getName, RecordComponent::getType));
            assertThat(components.get("sourceStatedAt")).as(type.getSimpleName()).isEqualTo(SourcePublishedTime.class);
            assertThat(components.get("retrievedAt")).as(type.getSimpleName()).isEqualTo(RecordedInstant.class);
        }
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_anUnstatedSourceTimeStaysUnknownAndIsNeverFilledFromRetrieval() {
        SourceCheck stored = SourceCheck.changedStored(SOURCE, "catalog", DAY, URI_164, BODY, 120L, 200, "\"v1\"",
                null, 1, REGISTRY, AT, SourcePublishedTime.unknown("source states no date"), AT, AT);
        assertThat(stored.sourceStatedAt().value()).isInstanceOf(KnownOrUnknown.Unknown.class);

        SourceCheck failed = SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.UPSTREAM_ERROR,
                "HTTP 404", 404, 1, REGISTRY, AT, AT, AT);
        assertThat(failed.sourceStatedAt().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(failed.sha256()).isNull();

        Instant amended = Instant.parse("2026-10-01T00:00:00Z");
        SourceCheck unchanged = SourceCheck.unchanged(SOURCE, "part-164", DAY, URI_164, BODY, 304, "\"v1\"", null, 1,
                REGISTRY, AT, SourcePublishedTime.known(amended), AT, AT);
        assertThat(unchanged.sourceStatedAt()).isEqualTo(SourcePublishedTime.known(amended));
        assertThat(unchanged.retrievedAt()).isEqualTo(AT);
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_outcomesCarryTheFieldsTheyNeedAndDetailIsBounded() {
        assertThatThrownBy(() -> SourceCheck.changedStored(SOURCE, "catalog", DAY, URI_164, null, 120L, 200, null,
                null, 1, REGISTRY, AT, SourcePublishedTime.unknown("none"), AT, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceCheck(SOURCE, "catalog", DAY, URI_164, CheckOutcome.UNCHANGED,
                FailureClass.TRANSIENT, "x", BODY, null, 304, null, null, 1, REGISTRY, AT,
                SourcePublishedTime.unknown("none"), AT, AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.TRANSIENT, "x",
                null, 0, REGISTRY, AT, AT, AT)).as("at least one attempt").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.TRANSIENT, "x",
                null, 1, REGISTRY, AT, AT, new RecordedInstant(Instant.parse("2026-11-22T07:00:00Z"))))
                .as("finished before started").isInstanceOf(IllegalArgumentException.class);

        SourceCheck longDetail = SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.UPSTREAM_ERROR,
                "line one\nline two " + "x".repeat(1000), 500, 1, REGISTRY, AT, AT, AT);
        assertThat(longDetail.failureDetail()).hasSize(500).doesNotContain("\n");
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_aFailureDetailHasNoNulOrOtherNonPrintableCharacterAndFitsTheColumn() {
        SourceCheck dirty = SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.UPSTREAM_ERROR,
                "bad\u0000value\u0085\u2028caf\u00e9\ud800" + "x".repeat(900), 200, 1, REGISTRY, AT, AT, AT);

        assertThat(dirty.failureDetail()).hasSize(500).matches("[\\x20-\\x7E]+");
    }
}
