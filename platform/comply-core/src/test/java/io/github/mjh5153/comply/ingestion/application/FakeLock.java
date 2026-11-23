package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

final class FakeLock implements SourceLock {
    final Set<LockKey> heldElsewhere = new HashSet<>();
    final Set<LockKey> held = new HashSet<>();

    @Override
    public Optional<Held> tryLock(LockKey key) {
        if (heldElsewhere.contains(key) || !held.add(key)) {
            return Optional.empty();
        }
        return Optional.of(() -> held.remove(key));
    }
}
