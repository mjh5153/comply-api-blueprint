package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.SourceFreshness;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/** The daily derived-state check (DATA-42): the published pointer and catalog freshness. Writes nothing. */
@Implements({"DATA-42"})
public final class DerivedStateCheck {
    private final PublishedPointerReconciler reconciler;
    private final SourceFreshness freshness;
    private final Clock clock;

    public DerivedStateCheck(PublishedPointerReconciler reconciler, SourceFreshness freshness, Clock clock) {
        this.reconciler = Objects.requireNonNull(reconciler, "reconciler");
        this.freshness = Objects.requireNonNull(freshness, "freshness");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Report run() {
        Instant now = clock.instant();
        Optional<PublishedPointerReconciler.Drift> drift = reconciler.check();
        Map<String, Optional<Long>> ages = new TreeMap<>();
        freshness.lastSuccessBySource().forEach((source, last) -> ages.put(source,
                last.map(at -> Math.max(0L, Duration.between(at, now).getSeconds()))));
        return new Report(drift, Collections.unmodifiableMap(ages), now);
    }

    public record Report(Optional<PublishedPointerReconciler.Drift> pointerDrift,
            Map<String, Optional<Long>> catalogAgeSeconds, Instant checkedAt) {
        public Report {
            Objects.requireNonNull(pointerDrift, "pointerDrift");
            Objects.requireNonNull(catalogAgeSeconds, "catalogAgeSeconds");
            Objects.requireNonNull(checkedAt, "checkedAt");
        }

        public boolean drifted() {
            return pointerDrift.isPresent();
        }
    }
}
