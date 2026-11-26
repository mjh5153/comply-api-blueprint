package io.github.mjh5153.comply.runtime.ingestion;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.IngestionRun;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import io.github.mjh5153.comply.normalization.application.NormalizationService;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Clock;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;

/**
 * One ingestion run for today's UTC date, then normalization of every stored artifact (ING-14). Exit 0 when every
 * due check has a recorded outcome, FAILED included; exit 1 when any outcome could not be recorded, so Cloud Run
 * retries the task (DEC-ACK). The exit code is set from the source checks before normalization starts, and
 * normalization contains every Throwable, so it never changes it: a draft has its own run status (umbrella §11.2). Command-line arguments are ignored: what to fetch comes only from the registry (SEC-09, NG-02). The log
 * carries no failure detail, response body, header or document content; those stay in the database rows.
 */
@Component
@Implements({"TF-06", "DEC-ACK", "OBS-28", "OBS-03", "ING-14", "OBS-07"})
public class IngestionRunner implements CommandLineRunner, ExitCodeGenerator {
    private static final Logger LOG = LoggerFactory.getLogger(IngestionRunner.class);
    private static final int HASH_PREFIX = "sha256:".length() + 12;
    private final IngestionRun run;
    private final NormalizationService normalization;
    private final Clock clock;
    private volatile int exitCode = 1;

    public IngestionRunner(IngestionRun run, NormalizationService normalization, Clock clock) {
        this.run = run;
        this.normalization = normalization;
        this.clock = clock;
    }

    @Override
    public void run(String... args) {
        LocalDate scheduledDate = LocalDate.now(clock);
        IngestionRun.Result result = run.run(scheduledDate);
        for (CheckReport report : result.reports()) {
            log(report);
        }
        for (IngestionRun.Unrecorded failure : result.failures()) {
            LOG.error("source check unrecorded", kv("event", "source_check_unrecorded"),
                    kv("scheduled_date", scheduledDate.toString()), kv("check", failure.check()),
                    kv("error_type", failure.errorType()));
        }
        for (SourceId source : result.lockedElsewhere()) {
            LOG.info("source locked by another run", kv("event", "source_locked_elsewhere"),
                    kv("source_id", source.value()), kv("scheduled_date", scheduledDate.toString()));
        }
        // The exit code depends only on the source checks, and is fixed before normalization starts (DEC-ACK).
        if (result.allRecorded()) {
            exitCode = 0;
        }
        normalize();
        if (result.allRecorded()) {
            LOG.info("ingestion run completed", kv("event", "ingestion_run_completed"),
                    kv("scheduled_date", scheduledDate.toString()), kv("checks", result.reports().size()));
        } else {
            LOG.error("ingestion run incomplete", kv("event", "ingestion_run_incomplete"),
                    kv("scheduled_date", scheduledDate.toString()), kv("unrecorded", result.unrecorded().size()));
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    /**
     * Every artifact's result is logged. No Throwable escapes: a failure of the whole run, including an Error such
     * as OutOfMemoryError, is logged by type only (OBS-03). The exit code is already set, so nothing here can change
     * it (DEC-ACK).
     */
    private void normalize() {
        try {
            NormalizationService.Result result = normalization.run();
            for (NormalizationReport report : result.reports()) {
                log(report);
            }
            for (NormalizationService.Unread unread : result.unread()) {
                LOG.error("normalization unrecorded", kv("event", "normalization_unrecorded"),
                        kv("source_id", unread.sourceId().value()), kv("request_key", unread.requestKey()),
                        kv("error_type", unread.errorType()));
            }
        } catch (Throwable t) {
            LOG.error("normalization run failed", kv("event", "normalization_run_failed"),
                    kv("error_type", t.getClass().getSimpleName()));
        }
    }

    private static void log(NormalizationReport report) {
        String hash = report.contentHash().value().substring(0, HASH_PREFIX);
        if (report.outcome() == NormalizationOutcome.UNRECORDED) {
            LOG.error("normalization unrecorded", kv("event", "normalization_unrecorded"),
                    kv("source_id", report.sourceId().value()), kv("request_key", report.requestKey()),
                    kv("artifact_hash", hash), kv("parser_id", report.parserId().wireName()),
                    kv("parser_version", report.parserVersion().value()), kv("error_type", report.errorType()));
            return;
        }
        Object[] fields = {kv("event", "normalization_result"), kv("source_id", report.sourceId().value()),
                kv("request_key", report.requestKey()), kv("artifact_hash", hash),
                kv("parser_id", report.parserId().wireName()), kv("parser_version", report.parserVersion().value()),
                kv("status", report.outcome().name()),
                kv("failure_reason", report.failure() == null ? null : report.failure().name()),
                kv("unit_count", report.unitCount()), kv("duration_ms", report.duration().toMillis()),
                kv("error_type", report.errorType())};
        if (report.outcome() == NormalizationOutcome.FAILED) {
            LOG.warn("artifact normalized", fields);
        } else {
            LOG.info("artifact normalized", fields);
        }
    }

    private static void log(CheckReport report) {
        SourceCheck check = report.check();
        Object[] fields = {kv("event", "source_check_recorded"), kv("source_id", check.sourceId().value()),
                kv("request_key", check.requestKey()), kv("scheduled_date", check.scheduledDate().toString()),
                kv("outcome", check.outcome().name()),
                kv("failure_class", check.failureClass() == null ? null : check.failureClass().name()),
                kv("http_status", check.httpStatus()), kv("attempts", check.attempts()),
                kv("retries", report.stats().retries()), kv("bytes", check.bytes()),
                kv("consecutive_failures", report.consecutiveFailures()), kv("stale", report.stale())};
        if (check.outcome() == CheckOutcome.FAILED) {
            LOG.warn("source check recorded", fields);
            if (check.failureClass() == FailureClass.POLICY_REJECTED) {
                // OBS-28: a security event. Names the check only; the URI, redirect target and failure detail are
                // remote-controlled and stay in the database row.
                LOG.warn("fetch rejected by policy", kv("event", "fetch_policy_rejected"), kv("security", true),
                        kv("source_id", check.sourceId().value()), kv("request_key", check.requestKey()),
                        kv("scheduled_date", check.scheduledDate().toString()));
            }
        } else {
            LOG.info("source check recorded", fields);
        }
    }
}
