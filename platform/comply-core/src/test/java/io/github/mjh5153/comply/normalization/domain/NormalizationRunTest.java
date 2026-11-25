package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-02", "INV-15", "TEST-15", "DOM-01"})
class NormalizationRunTest {
    private static final ContentHash HASH = ContentHash.of(new byte[] {7});
    private static final ContentHash REGISTRY = ContentHash.of(new byte[] {9});
    private static final ReuseKey KEY = ReuseKey.current(HASH, ParserId.ECFR_FULL_XML);
    private static final RecordedInstant PROCESSED = new RecordedInstant(Instant.parse("2026-11-23T06:00:00Z"));

    private static NormalizedDocument document(SourceEffectiveTime effective) {
        return new NormalizedDocument(List.of(new NormalizedUnit("ecfr:45/164", null, 1, UnitKind.PART, Map.of())),
                SourcePublishedTime.unknown("eCFR states no publication time"), effective,
                NormalizedDocument.ECFR_EDITION_NOTE);
    }

    @Test
    @Tag("NORM-02")
    @Tag("INV-15")
    @Tag("TEST-15")
    void NORM02_INV15_TEST15_unknownSourceTimesStayUnknownAndApartFromProcessingTime() {
        NormalizationRun run = NormalizationRun.succeeded(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, document(SourceEffectiveTime.unknown("no amendment date")), PROCESSED);

        assertThat(run.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(run.sourceEffective().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(run.processedAt()).isEqualTo(PROCESSED);

        NormalizationRun dated = NormalizationRun.succeeded(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, document(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z"))),
                PROCESSED);
        assertThat(dated.sourceEffective()).isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(dated.processedAt().value()).isNotEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
    }

    @Test
    @Tag("DOM-01")
    void DOM01_aRunIsEitherSucceededWithUnitsOrFailedWithAFixedReasonAndNoUnits() {
        NormalizationRun failed = NormalizationRun.failed(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, NormalizationFailure.XML_FORBIDDEN_CONSTRUCT, PROCESSED);

        assertThat(failed.status()).isEqualTo(NormalizationStatus.FAILED);
        assertThat(failed.unitCount()).isZero();
        assertThat(failed.editionNote()).isNull();
        assertThatThrownBy(() -> new NormalizationRun(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, NormalizationStatus.SUCCEEDED, NormalizationFailure.PARSE_ERROR, 1,
                failed.sourcePublished(), failed.sourceEffective(), null, PROCESSED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizationRun(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, NormalizationStatus.SUCCEEDED, null, 0,
                failed.sourcePublished(), failed.sourceEffective(), null, PROCESSED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(NormalizationFailure.values()).extracting(Enum::name).containsExactly("SCHEMA_INVALID",
                "PARSE_ERROR", "XML_FORBIDDEN_CONSTRUCT", "ARTIFACT_UNREADABLE", "UNIT_INVALID", "INPUT_TOO_LARGE",
                "INTERNAL_ERROR");
    }
}
