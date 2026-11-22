package io.github.mjh5153.comply.adapters.fetch;

import java.time.Duration;

/** Waits; replaced in tests so rate-limit and retry waits take no real time. */
public interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;

    static Sleeper system() {
        return duration -> Thread.sleep(duration.toMillis());
    }
}
