package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/** Really sleeps (no faked time, spec D6) and adds up how long. */
public final class RecordingSleeper implements Sleeper {
    private final Sleeper delegate;
    private final AtomicLong nanos = new AtomicLong();

    public RecordingSleeper(Sleeper delegate) {
        this.delegate = delegate;
    }

    @Override
    public void sleep(Duration duration) throws InterruptedException {
        nanos.addAndGet(duration.toNanos());
        delegate.sleep(duration);
    }

    public double seconds() {
        return nanos.get() / 1e9;
    }
}
