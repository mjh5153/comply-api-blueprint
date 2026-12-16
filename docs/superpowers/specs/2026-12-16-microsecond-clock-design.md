# Microsecond clock: design

Date: 2026-12-16. Branch: `worktree-comply-crawler-normalizer-scan`, base `bc21c9c` (= `origin/platform`).

## Problem

The second CI run on `platform` (run 49832671736, `bc21c9c`) failed two `comply-api` integration tests:

- `ExplanationApiIT` line 69: a repeated request returns a different `createdAt`.
- `TenantLifecycleApiIT` line 100: a repeated request returns a different `requestedAt`.

On Linux, `Clock.systemUTC()` gives nanosecond precision. PostgreSQL stores `timestamptz` to the microsecond. The
first response shows the time held in memory (nanoseconds); the repeat reads the stored row (microseconds). The two
strings differ. On macOS the system clock ticks in microseconds, so the tests pass locally.

Some domain records already round in their constructors (`truncatedTo(ChronoUnit.MICROS)` in `Scan`, `ScanResult`,
`FactAssertion`, `OperatingContextVersion`, `AssessmentScopeVersion`). `StoredExplanation` and `TenantDeletion` do
not, and about 34 domain files hold `Instant` fields, so other records may carry the same latent fault.

This is a precision mismatch on one machine. It has nothing to do with ordering across machines, so nothing like
Spanner TrueTime is needed.

## Decisions

| # | Decision |
|---|----------|
| D1 | Approach A (human, 2026-12-16, "Approve approach A"): round at the clock. Every production clock gives microsecond precision, so every recorded time already matches what PostgreSQL stores. |
| D2 | One helper, `SystemClock.utc()`, in `comply-core` package `io.github.mjh5153.comply.shared.domain` (beside `RecordedInstant`). It returns `Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000))`. The class is final, with a private constructor and no other members. |
| D3 | Every production (`src/main`) use of `Clock.systemUTC()` outside `SystemClock` is replaced with `SystemClock.utc()`. |
| D4 | The existing per-record `truncatedTo(ChronoUnit.MICROS)` calls stay. They are harmless and still protect values that do not come from a clock, such as parsed input. |
| D5 | An ArchUnit rule stops the bug from returning: no production class except `SystemClock` may call `Clock.systemUTC()`. |
| D6 | The Java version needs no change: `ci.yml` and `platform/pom.xml` both use Java 17. |

## Changes

### 1. `SystemClock` (new)

`platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/SystemClock.java`:

```java
/** The production UTC clock, at PostgreSQL's microsecond precision. */
public final class SystemClock {
    private static final Duration MICROSECOND = Duration.ofNanos(1_000);

    private SystemClock() {
    }

    public static Clock utc() {
        return Clock.tick(Clock.systemUTC(), MICROSECOND);
    }
}
```

`Clock.tick` rounds down to the nearest whole microsecond, which is what `truncatedTo(MICROS)` does.

### 2. Call sites (production only)

| Module | File | Lines today |
|--------|------|-------------|
| comply-api | `config/AiConfiguration.java` | 59, 64 |
| comply-api | `config/ExplanationConfiguration.java` | 91, 111 |
| comply-api | `config/LifecycleConfiguration.java` | 86, 97, 103 |
| comply-api | `config/ReviewConfiguration.java` | 39, 49, 54 |
| comply-api | `config/ScanConfiguration.java` | 74, 112, 117, 130, 135, 141, 146 |
| comply-scan-worker | `WorkerConfiguration.java` | 140, 147 |
| comply-ingestion | `IngestionConfiguration.java` | 67 (the `Clock` bean) |
| comply-adapters | `fetch/MetadataServerToken.java` | 42 |
| comply-adapters | `identity/GoogleOidcVerifier.java` | 80 |
| comply-adapters | `identity/IdentityPlatformVerifier.java` | 99 |

These are the sites `git grep "Clock.systemUTC()"` finds in `src/main` at `bc21c9c`. The ArchUnit rule (D5) is the
check that none are missed. Production code has no `Instant.now()` or `OffsetDateTime.now()` calls today; the rule
does not cover them, and adding them is out of scope.

### 3. Tests

- **Unit test** in `comply-core` (`SystemClockTest`): many samples of `SystemClock.utc().instant()` all have
  `getNano() % 1_000 == 0`, and the clock's zone is UTC. It checks the clock itself, so it is meaningful on any OS.
- **ArchUnit rule** in `comply-traceability-check` `ArchitectureTest`: no class other than `SystemClock` calls
  `java.time.Clock.systemUTC()`. It uses the existing imported platform classes, which exclude tests. It is checked to
  fail first, by running it before the call sites change. The requirement tag is chosen at Gate B from the existing
  requirement table; no new requirement ID is added.
- **End to end:** `ExplanationApiIT` and `TenantLifecycleApiIT` already cover the failure. They pass on macOS either
  way, so the decisive proof is a green `platform` CI run on Linux after an approved push.
- The full `clean verify -Dcomply.phase=RGW-5` runs before the branch is offered for push.

## Rollout

1. The work is committed on `worktree-comply-crawler-normalizer-scan`.
2. After the final review, the local `platform` branch fast-forwards to the new head.
3. Pushing `platform` needs the human's approval. CI on Linux then proves the fix, and the `images` job runs.

## Out of scope

- Letting PostgreSQL set timestamps (`now()` with `RETURNING`).
- Removing the existing per-record `truncatedTo(MICROS)` calls.
- Test code that uses `Clock.fixed` or `Clock.systemUTC()`.
- `Instant.now()` and other clock-free time sources.
- Any GCP change, Terraform plan or apply, or Cloud Run deploy.
