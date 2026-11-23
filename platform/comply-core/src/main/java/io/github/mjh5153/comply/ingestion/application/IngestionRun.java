package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.IngestionTelemetry;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One run for one scheduled date: every enabled source with a due request, one source at a time, each under its
 * advisory lock (ING-04, ING-05). A source locked by another run is skipped and left to that run. A request whose
 * outcome could not be recorded marks the run as failed; the source's other requests and the remaining sources
 * still run (DEC-ACK).
 */
@Implements({"ING-04", "ING-05", "REL-01", "ARCH-12", "DEC-ACK", "AC-01"})
public final class IngestionRun {
    private final SourceRegistry registry;
    private final CheckSource checkSource;
    private final SourceCheckRepository checks;
    private final SourceLock lock;
    private final IngestionTelemetry telemetry;

    public IngestionRun(SourceRegistry registry, CheckSource checkSource, SourceCheckRepository checks,
            SourceLock lock, IngestionTelemetry telemetry) {
        this.registry = registry;
        this.checkSource = checkSource;
        this.checks = checks;
        this.lock = lock;
        this.telemetry = telemetry;
    }

    public record Result(List<CheckReport> reports, List<String> unrecorded, List<SourceId> lockedElsewhere) {
        public Result {
            reports = List.copyOf(reports);
            unrecorded = List.copyOf(unrecorded);
            lockedElsewhere = List.copyOf(lockedElsewhere);
        }

        public boolean allRecorded() {
            return unrecorded.isEmpty();
        }
    }

    public Result run(LocalDate scheduledDate) {
        List<CheckReport> reports = new ArrayList<>();
        List<String> unrecorded = new ArrayList<>();
        List<SourceId> lockedElsewhere = new ArrayList<>();
        for (SourceDefinition source : registry.enabled()) {
            String current = source.sourceId().value() + "/*";
            try {
                if (due(source, scheduledDate).isEmpty()) {
                    continue;
                }
                Optional<SourceLock.Held> held = lock.tryLock(LockKey.of(source.sourceId(), scheduledDate));
                if (held.isEmpty()) {
                    lockedElsewhere.add(source.sourceId());
                    continue;
                }
                try (SourceLock.Held ignored = held.get()) {
                    // Re-read under the lock: another run may have finished this source in between.
                    for (SourceRequest request : due(source, scheduledDate)) {
                        current = source.sourceId().value() + "/" + request.key();
                        try {
                            checkSource.check(source, request, scheduledDate).ifPresent(report -> {
                                reports.add(report);
                                telemetry.recorded(source, report);
                            });
                        } catch (RuntimeException e) {
                            // Each request fails alone: only a failure to read or record lands here (DEC-ACK).
                            unrecorded.add(current);
                        }
                    }
                }
            } catch (RuntimeException e) {
                unrecorded.add(current);
            }
        }
        return new Result(reports, unrecorded, lockedElsewhere);
    }

    private List<SourceRequest> due(SourceDefinition source, LocalDate scheduledDate) {
        return source.requests().stream()
                .filter(request -> !checks.hasCheck(source.sourceId(), request.key(), scheduledDate)).toList();
    }
}
