package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.adapters.fetch.MutableClock;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.adapters.store.testing.InMemoryRawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.core.io.ClassPathResource;

/**
 * Everything one job test controls: a hand-moved clock, a sleeper that moves it instead of sleeping, an in-memory
 * raw store, record failures to inject, and the production registry under ids unique to this test.
 */
final class IngestionFixture {
    static final String NIST = "nist-sp-800-53-r5-oscal";
    static final String ECFR = "ecfr-title45-hipaa";
    static final Instant START = Instant.parse("2026-11-20T06:00:00Z");

    final TlsUpstreams upstreams;
    final MutableClock clock = new MutableClock(START);
    final List<Duration> sleeps = Collections.synchronizedList(new ArrayList<>());
    final InMemoryRawArtifactStore store = new InMemoryRawArtifactStore();
    final Set<SourceId> failRecordsFor = ConcurrentHashMap.newKeySet();
    final AtomicBoolean failNormalizations = new AtomicBoolean();
    final java.util.concurrent.atomic.AtomicReference<Error> normalizationError =
            new java.util.concurrent.atomic.AtomicReference<>();
    final RecordingSpanExporter spans = new RecordingSpanExporter();
    final SourceRegistry registry;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    IngestionFixture(TlsUpstreams upstreams) {
        this.upstreams = upstreams;
        Map<String, String> files = new LinkedHashMap<>();
        for (String id : List.of(NIST, ECFR)) {
            String yaml = classpath("sources/" + id + ".yaml");
            String renamed = yaml.replace("\nsourceId: " + id + "\n", "\nsourceId: " + id + "-" + suffix + "\n");
            if (renamed.equals(yaml)) {
                throw new IllegalStateException("sources/" + id + ".yaml has no 'sourceId: " + id + "' line");
            }
            files.put(id + "-" + suffix + ".yaml", renamed);
        }
        this.registry = SourceRegistryLoader.fromYaml(files);
    }

    Sleeper sleeper() {
        return duration -> {
            sleeps.add(duration);
            clock.advance(duration);
        };
    }

    SourceId nist() {
        return new SourceId(NIST + "-" + suffix);
    }

    SourceId ecfr() {
        return new SourceId(ECFR + "-" + suffix);
    }

    LocalDate day() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    void nextDay() {
        clock.advance(Duration.ofDays(1));
    }

    /**
     * Whitespace that every parser skips, unique to this fixture: appended to the served artifacts, it gives this
     * test its own content hashes, so its first run normalizes from scratch whatever other tests stored.
     */
    String trailingWhitespace() {
        StringBuilder out = new StringBuilder("\n");
        for (char c : suffix.toCharArray()) {
            int nibble = Character.digit(c, 16);
            for (int bit = 3; bit >= 0; bit--) {
                out.append((nibble >> bit & 1) == 1 ? '\t' : ' ');
            }
        }
        return out.append('\n').toString();
    }

    private static String classpath(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
