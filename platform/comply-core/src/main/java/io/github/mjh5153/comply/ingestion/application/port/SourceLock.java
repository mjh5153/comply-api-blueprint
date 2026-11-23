package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.util.Optional;

/** A non-blocking, process-crash-safe lock held for one source's work (ING-05, ARCH-12). */
@Implements({"ING-05", "ARCH-12"})
public interface SourceLock {
    /** Empty when another run holds the key. */
    Optional<Held> tryLock(LockKey key);

    interface Held extends AutoCloseable {
        @Override
        void close();
    }
}
