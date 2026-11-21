package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Implements({"DATA-24"})
public final class DerivedCopyRegistry {
    private final List<DerivedCopy> copies = new ArrayList<>();

    public synchronized void register(DerivedCopy copy) {
        Objects.requireNonNull(copy, "copy");
        if (copies.stream().anyMatch(c -> c.name().equals(copy.name()))) {
            throw new IllegalArgumentException("derived copy already registered: " + copy.name());
        }
        copies.add(copy);
    }

    public synchronized List<DerivedCopy> all() {
        return List.copyOf(copies);
    }
}
