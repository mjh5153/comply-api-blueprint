package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-05"})
class LockKeyTest {

    @Test
    @Tag("ING-05")
    void ING05_theLockKeyIsStablePerSourceAndDayAndDiffersAcrossEither() {
        SourceId ecfr = SourceId.of("ecfr-title45-hipaa");
        SourceId nist = SourceId.of("nist-sp-800-53-r5-oscal");
        LocalDate day = LocalDate.of(2026, 11, 22);

        assertThat(LockKey.of(ecfr, day)).isEqualTo(LockKey.of(ecfr, day));
        assertThat(LockKey.of(ecfr, day).value()).isEqualTo(LockKey.of(ecfr, LocalDate.parse("2026-11-22")).value());
        assertThat(LockKey.of(ecfr, day)).isNotEqualTo(LockKey.of(nist, day));
        assertThat(LockKey.of(ecfr, day)).isNotEqualTo(LockKey.of(ecfr, day.plusDays(1)));
    }
}
