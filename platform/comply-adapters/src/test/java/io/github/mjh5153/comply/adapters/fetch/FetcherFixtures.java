package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.RetryPolicy;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Random;

/** Shared builders for fetcher tests. Only {@link #fetcher} knows the SecureFetcher constructor. */
final class FetcherFixtures {
    static final String USER_AGENT = "ComplyIngestion/test (+https://github.com/mjh5153/comply-api-blueprint)";
    static final String BASE = "https://www.ecfr.gov/api/versioner/v1/";
    static final AllowRule ECFR = new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/",
            List.of("part=160", "part=162", "part=164"));
    static final List<String> MIME = List.of("application/json", "application/xml");

    private FetcherFixtures() {
    }

    static FetchRequest request(String pathAndQuery) {
        return new FetchRequest(URI.create(BASE + pathAndQuery), ECFR, MIME, 600, null, null);
    }

    static FetchLimits small() {
        return new FetchLimits(Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(5), 1024, 4096, 3);
    }

    /** One attempt, real clock and sleeps: the Task 3 and 4 tests need no retries. */
    static SecureFetcher fetcher(FetcherNetwork network, FetchLimits limits, Path tempDir) {
        return fetcher(network, limits, new RetryPolicy(1, Duration.ofSeconds(1), Duration.ofSeconds(30),
                new Random(0)), Sleeper.system(), Clock.systemUTC(), tempDir);
    }

    /** The rate limiter keeps the real clock so its short waits do not show up as retry waits. */
    static SecureFetcher fetcher(FetcherNetwork network, FetchLimits limits, RetryPolicy policy, Sleeper sleeper,
            Clock clock, Path tempDir) {
        return new SecureFetcher(network, limits, policy, new HostRateLimiter(Clock.systemUTC(), Sleeper.system()),
                sleeper, clock, USER_AGENT, tempDir);
    }

    static FetchFailedException failureOf(SecureFetcher fetcher, FetchRequest request) {
        try (FetchResult result = fetcher.fetch(request)) {
            throw new AssertionError("expected a failure, got HTTP " + result.httpStatus());
        } catch (FetchFailedException e) {
            return e;
        }
    }
}
