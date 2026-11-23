package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.failureOf;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.RetryPolicy;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"REL-03", "REL-04", "REL-05"})
class SecureFetcherRetryTest {

    static TlsUpstreams upstreams;

    @TempDir
    Path tempDir;

    MutableClock clock;
    List<Duration> waits;
    SecureFetcher fetcher;

    @BeforeAll
    static void start() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stop() {
        upstreams.close();
    }

    @BeforeEach
    void setUp() {
        upstreams.reset();
        clock = new MutableClock(Instant.parse("2026-11-22T10:00:00Z"));
        waits = new ArrayList<>();
        fetcher = FetcherFixtures.fetcher(upstreams.network(), FetchLimits.production(),
                RetryPolicy.standard(new Random(3)), d -> {
                    waits.add(d);
                    clock.advance(d);
                }, clock, tempDir);
    }

    /** Responds with each response in turn, then repeats the last one. */
    void sequence(ResponseDefinitionBuilder... responses) {
        String state = STARTED;
        for (int i = 0; i < responses.length; i++) {
            String next = i + 1 < responses.length ? "step-" + (i + 1) : state;
            upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/x"))
                    .inScenario("retry").whenScenarioStateIs(state).willReturn(responses[i])
                    .willSetStateTo(next));
            state = next;
        }
    }

    static ResponseDefinitionBuilder status(int code) {
        return aResponse().withStatus(code);
    }

    static ResponseDefinitionBuilder ok() {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/xml").withBody("<ok/>");
    }

    @Test
    @Tag("REL-03")
    void REL03_transientFailuresAreRetriedUpToThreeAttemptsAndOthersAreNot() throws Exception {
        sequence(status(503), status(502), ok());
        try (FetchResult result = fetcher.fetch(request("x?part=164"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
            assertThat(result.stats().attempts()).isEqualTo(3);
            assertThat(result.stats().retries()).isEqualTo(2);
        }
        assertThat(waits).hasSize(2);

        setUp();
        sequence(status(503));
        FetchFailedException exhausted = failureOf(fetcher, request("x?part=164"));
        assertThat(exhausted.failureClass()).isEqualTo(FailureClass.TRANSIENT);
        assertThat(exhausted.httpStatus()).isEqualTo(503);
        assertThat(exhausted.stats().attempts()).isEqualTo(3);
        assertThat(upstreams.wireMock().getAllServeEvents()).hasSize(3);

        for (int code : List.of(404, 500, 403)) {
            setUp();
            sequence(status(code), ok());
            FetchFailedException once = failureOf(fetcher, request("x?part=164"));
            assertThat(once.failureClass()).as("" + code).isEqualTo(FailureClass.UPSTREAM_ERROR);
            assertThat(once.stats().attempts()).as("" + code).isEqualTo(1);
            assertThat(upstreams.wireMock().getAllServeEvents()).as("" + code).hasSize(1);
            assertThat(waits).as("" + code).isEmpty();
        }

        setUp();
        sequence(aResponse().withStatus(200).withHeader("Content-Type", "text/html").withBody("x"), ok());
        assertThat(failureOf(fetcher, request("x?part=164")).failureClass()).isEqualTo(FailureClass.LIMIT_EXCEEDED);
        assertThat(upstreams.wireMock().getAllServeEvents()).as("limits are not retried").hasSize(1);
    }

    @Test
    @Tag("REL-04")
    void REL04_waitsBetweenAttemptsStayUnderTheExponentialCeiling() throws Exception {
        sequence(status(504), status(504), ok());
        try (FetchResult result = fetcher.fetch(request("x?part=164"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
        }
        assertThat(waits).hasSize(2);
        assertThat(waits.get(0)).isLessThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(waits.get(1)).isLessThanOrEqualTo(Duration.ofSeconds(2));
    }

    @Test
    @Tag("REL-05")
    void REL05_retryAfterIsHonouredButNeverPastTheTotalBudget() throws Exception {
        sequence(status(429).withHeader("Retry-After", "7"), ok());
        try (FetchResult result = fetcher.fetch(request("x?part=164"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
        }
        assertThat(waits).hasSize(1);
        assertThat(waits.get(0)).isGreaterThanOrEqualTo(Duration.ofSeconds(7));

        setUp();
        sequence(status(503).withHeader("Retry-After", "600"), ok());
        FetchFailedException tooLong = failureOf(fetcher, request("x?part=164"));
        assertThat(tooLong.failureClass()).isEqualTo(FailureClass.TRANSIENT);
        assertThat(tooLong.stats().attempts()).isEqualTo(1);
        assertThat(waits).as("a wait past the 5-minute budget is not taken").isEmpty();
        assertThat(upstreams.wireMock().getAllServeEvents()).hasSize(1);
    }
}
