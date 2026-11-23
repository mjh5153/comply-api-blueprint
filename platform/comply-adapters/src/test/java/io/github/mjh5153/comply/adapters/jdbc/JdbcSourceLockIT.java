package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-05", "ARCH-12"})
class JdbcSourceLockIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("ING-05")
    @Tag("ARCH-12")
    void ING05_ARCH12_aHeldKeyIsRefusedToAnotherSessionUntilReleased() {
        JdbcSourceLock first = new JdbcSourceLock(DB.loginAs("ingestion_rw").dataSource());
        JdbcSourceLock second = new JdbcSourceLock(DB.loginAs("ingestion_rw").dataSource());
        LockKey key = LockKey.of(SourceChecks.freshSource(), LocalDate.of(2026, 11, 22));
        LockKey other = LockKey.of(SourceChecks.freshSource(), LocalDate.of(2026, 11, 22));

        Optional<SourceLock.Held> held = first.tryLock(key);
        assertThat(held).isPresent();
        assertThat(second.tryLock(key)).as("held by the first session").isEmpty();
        try (SourceLock.Held unrelated = second.tryLock(other).orElseThrow()) {
            assertThat(unrelated).isNotNull();
        }

        held.get().close();
        try (SourceLock.Held now = second.tryLock(key).orElseThrow()) {
            assertThat(first.tryLock(key)).as("now held by the second session").isEmpty();
        }
    }
}
