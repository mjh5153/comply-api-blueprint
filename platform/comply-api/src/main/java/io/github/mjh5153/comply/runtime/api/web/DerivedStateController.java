package io.github.mjh5153.comply.runtime.api.web;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.runtime.api.security.ScanOperatorAccess;
import io.github.mjh5153.comply.scan.application.DerivedStateCheck;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import net.logstash.logback.argument.StructuredArgument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The scheduled derived-state check (DATA-42): is current_published in agreement with the publication record, and how
 * old is each catalog source's last success. Operator tenant with DERIVED_STATE_CHECK only; nothing is written.
 */
@RestController
@Implements({"DATA-42"})
public class DerivedStateController {
    static final String ROLE = "DERIVED_STATE_CHECK";
    private static final Logger LOG = LoggerFactory.getLogger(DerivedStateController.class);

    private final DerivedStateCheck check;
    private final ScanOperatorAccess access;
    private final AtomicInteger drift = new AtomicInteger();

    public DerivedStateController(DerivedStateCheck check, ScanOperatorAccess access, MeterRegistry registry) {
        this.check = check;
        this.access = access;
        Gauge.builder("comply.derived_state.drift", drift, AtomicInteger::get)
                .tag("copy", "published_pointer")
                .description("1 when current_published disagrees with the publication record at the last check")
                .register(registry);
    }

    @PostMapping("/internal/derived-state/check")
    public DerivedStateResponse check() {
        access.require(ROLE);
        DerivedStateCheck.Report report;
        try {
            report = check.run();
        } catch (RuntimeException e) {
            LOG.error("derived-state check failed", kv("event", "derived_state_check_failed"),
                    kv("error_type", e.getClass().getSimpleName()));
            throw new LifecycleException(LifecycleError.DERIVED_STATE_CHECK_FAILED);
        }
        drift.set(report.drifted() ? 1 : 0);
        OptionalLong stalest = report.catalogAgeSeconds().values().stream()
                .flatMap(Optional::stream).mapToLong(Long::longValue).max();
        List<StructuredArgument> fields = new ArrayList<>(List.of(
                kv("event", "derived_state_checked"),
                kv("drift", report.drifted()),
                kv("sources", report.catalogAgeSeconds().size())));
        report.pointerDrift().ifPresent(d -> fields.add(kv("reason", d.reason())));
        stalest.ifPresent(s -> fields.add(kv("stalest_age_seconds", s)));
        LOG.info("derived state checked", fields.toArray());
        return DerivedStateResponse.of(report);
    }

    @JsonInclude(value = JsonInclude.Include.ALWAYS, content = JsonInclude.Include.ALWAYS)
    public record DerivedStateResponse(Pointer pointer, Map<String, Long> catalogAgeSeconds, String checkedAt) {
        static DerivedStateResponse of(DerivedStateCheck.Report report) {
            Map<String, Long> ages = new LinkedHashMap<>();
            report.catalogAgeSeconds().forEach((source, age) -> ages.put(source, age.orElse(null)));
            Pointer pointer = report.pointerDrift()
                    .map(d -> new Pointer("DRIFT", d.reason()))
                    .orElse(new Pointer("AGREE", null));
            return new DerivedStateResponse(pointer, ages, report.checkedAt().toString());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Pointer(String status, String reason) {
    }
}
