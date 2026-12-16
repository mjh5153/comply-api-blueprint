# Microsecond clock Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- Every production clock ticks in whole microseconds, so a time held in memory equals the time PostgreSQL stores.
- This fixes the Linux-only CI failures in `ExplanationApiIT` (line 69) and `TenantLifecycleApiIT` (line 100).
- An ArchUnit rule stops a raw `Clock.systemUTC()` from coming back into production code.
- Nothing leaves this machine: no push, no `terraform`, no `gcloud`.

**Architecture:**
- New `SystemClock.utc()` in `comply-core` (`io.github.mjh5153.comply.shared.domain`) returns
  `Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000))`.
- The 23 production `Clock.systemUTC()` calls in `comply-api`, `comply-scan-worker`, `comply-ingestion` and
  `comply-adapters` become `SystemClock.utc()`.
- `ArchitectureTest` gains a rule: no class except `SystemClock` calls `Clock.systemUTC()`.

**Tech Stack:** Java 17 (`<java.version>17</java.version>`), JUnit 5 with AssertJ, ArchUnit (already in
`comply-traceability-check`). No dependency changes.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-16-microsecond-clock-design.md`, approved at Gate A on 2026-12-16 ("Approve", on bba2325).
- Failure evidence: CI run 49832671736 on `platform` at `bc21c9c`.

**Status:** Gate B approved 2026-12-16 ("Approve microsecond clock plan", on 84eee44). Executing.

## Decisions for Gate B

1. **D1: requirement tag.** Both new tests carry `@Tag("SEC-06")` and start with `SEC06_`.
   - SEC-06 is "Apply tenant-aware idempotency, concurrency, rate, token, and monthly cost limits" (P4b, IMPLEMENTED).
   - Both failures are idempotent repeats that must return the same body, so SEC-06 is the requirement this protects.
   - No new requirement ID is added, and no `@Implements` list changes (other `ArchitectureTest` tags, such as SEC-01, are not in its `@Implements` list either).
2. **D2: two tasks.** Task 1 adds the helper and its unit test. Task 2 adds the ArchUnit rule (RED against today's call sites), replaces the call sites (GREEN), and ends with the full `clean verify`.
3. **D3: `platform` branch.** After the final review, the local `platform` branch fast-forwards to the final commit (`git branch -f platform <sha>`). It is not pushed by this plan; pushing needs the human's approval.

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.** New test methods start with the ID without hyphens and carry one `@Tag` per ID, as the existing tests do.
- **Exact values:**
  - class: `io.github.mjh5153.comply.shared.domain.SystemClock`, `public final`, private constructor, one method `public static Clock utc()`;
  - precision: `Duration.ofNanos(1_000)` through `Clock.tick`.
- **Unchanged:** the existing `truncatedTo(ChronoUnit.MICROS)` calls in `comply-core` domain records; all test code (`src/test`), including its `Clock.systemUTC()` and `Clock.fixed` uses.
- **Out of scope:** `Instant.now()` and other clock-free time sources (none exist in production code today); letting PostgreSQL set timestamps.
- **No dependency changes:** no `pom.xml` changes.

### Safety

- **Cloud.** No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no image push, no deploy.
- **Git.**
  - No push.
  - No change to `main` or to the main checkout.
  - Stage by explicit path; no amend, rebase or squash.
  - No attribution lines in commit messages.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched.

### Commands

Maven needs the Bash sandbox disabled.

- Core narrow test: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='SystemClockTest' -Dsurefire.failIfNoSpecifiedTests=false`
- Architecture narrow test: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='ArchitectureTest' -Dsurefire.failIfNoSpecifiedTests=false`
- Full: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-5` (about 22 minutes; send output to a scratchpad log).

---

### Task 1: `SystemClock` ticks in microseconds

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/SystemClock.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/SystemClockTest.java`

**Interfaces:**
- Produces: `io.github.mjh5153.comply.shared.domain.SystemClock.utc()`, returning `java.time.Clock`. Task 2 uses it at every call site and names the class in its ArchUnit rule.

- [ ] **Step 1: Write the failing test.** Create `SystemClockTest.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SystemClockTest {

    @Test
    @Tag("SEC-06")
    void SEC06_theProductionClockIsUtcAndTicksInWholeMicrosecondsLikePostgres() {
        Clock clock = SystemClock.utc();

        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        Instant previous = Instant.MIN;
        for (int i = 0; i < 10_000; i++) {
            Instant now = clock.instant();
            assertThat(now.getNano() % 1_000).as("sub-microsecond nanos in %s", now).isZero();
            assertThat(now).isAfterOrEqualTo(previous);
            previous = now;
        }
        assertThat(Clock.systemUTC().instant()).isCloseTo(clock.instant(), within(1, ChronoUnit.SECONDS));
    }
}
```

- [ ] **Step 2: Run it and watch it fail.**
  Run the core narrow test. Expected: compilation failure, `cannot find symbol ... SystemClock`.

- [ ] **Step 3: Write the helper.** Create `SystemClock.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.time.Clock;
import java.time.Duration;

/**
 * The production UTC clock, at PostgreSQL's microsecond precision.
 *
 * <p>On Linux, {@link Clock#systemUTC()} reads nanoseconds, but {@code timestamptz} stores microseconds, so a time
 * kept in memory would differ from the same time read back. Production code takes its clock from here; an
 * ArchUnit rule forbids {@code Clock.systemUTC()} anywhere else.
 */
public final class SystemClock {

    private static final Duration MICROSECOND = Duration.ofNanos(1_000);

    private SystemClock() {
    }

    public static Clock utc() {
        return Clock.tick(Clock.systemUTC(), MICROSECOND);
    }
}
```

- [ ] **Step 4: Run it and watch it pass.**
  Run the core narrow test. Expected: `Tests run: 1, Failures: 0`, BUILD SUCCESS.
  (On macOS the nanosecond check would also hold for a raw clock; the RED in Step 2 is the compile failure. The check is meaningful on Linux CI.)

- [ ] **Step 5: Commit.**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/SystemClock.java platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/SystemClockTest.java
git commit -m "Add a UTC clock that ticks in PostgreSQL's microseconds"
```

---

### Task 2: Production code takes its clock only from `SystemClock`

**Files:**
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java`
- Modify (all under `platform/`), replacing each `Clock.systemUTC()` with `SystemClock.utc()`:

| Module file | Lines at `bc21c9c` |
|-------------|--------------------|
| `comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/AiConfiguration.java` | 59, 64 |
| `comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ExplanationConfiguration.java` | 91, 111 |
| `comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/LifecycleConfiguration.java` | 86, 97, 103 |
| `comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ReviewConfiguration.java` | 39, 49, 54 |
| `comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ScanConfiguration.java` | 74, 112, 117, 130, 135, 141, 146 |
| `comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/WorkerConfiguration.java` | 140, 147 |
| `comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionConfiguration.java` | 67 |
| `comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/MetadataServerToken.java` | 42 |
| `comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifier.java` | 80 |
| `comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifier.java` | 99 |

**Interfaces:**
- Consumes: `SystemClock.utc()` from Task 1.

- [ ] **Step 1: Write the failing rule.** In `ArchitectureTest`, add `import java.time.Clock;` and
  `import io.github.mjh5153.comply.shared.domain.SystemClock;` (keep the import block sorted as it is), and add this test after
  `ARCH05_ARCH24_domainIsImmutableAndInjectionIsConstructorOnly`:

```java
    @Test
    @Tag("SEC-06")
    void SEC06_productionCodeTakesItsClockOnlyFromTheMicrosecondSystemClock() {
        // A raw Clock.systemUTC() reads nanoseconds on Linux; PostgreSQL keeps microseconds, so an idempotent repeat
        // that reads the stored row would return a different time from the first response.
        noClasses().that().doNotBelongToAnyOf(SystemClock.class)
                .should().callMethod(Clock.class, "systemUTC")
                .check(classes);
    }
```

- [ ] **Step 2: Run it and watch it fail.**
  Run the architecture narrow test. Expected: `SEC06_productionCodeTakesItsClockOnlyFromTheMicrosecondSystemClock` fails, and its
  message lists the call sites in the table above (23 calls). The other `ArchitectureTest` tests pass.

- [ ] **Step 3: Replace the call sites.** In each file in the table:
  - replace every `Clock.systemUTC()` with `SystemClock.utc()`;
  - add `import io.github.mjh5153.comply.shared.domain.SystemClock;` in sorted position;
  - remove `import java.time.Clock;` only if the file no longer names `Clock` anywhere.

  Then confirm none remain:

```bash
git grep -n "Clock.systemUTC()" -- 'platform/*/src/main/**'
```

  Expected: exactly one line, in `comply-core/.../shared/domain/SystemClock.java`.

- [ ] **Step 4: Run the rule and watch it pass.**
  Run the architecture narrow test. Expected: all `ArchitectureTest` tests pass, BUILD SUCCESS.

- [ ] **Step 5: Run the full build.**
  Run the full command, with output to `<scratchpad>/mc-verify.log`. Expected: BUILD SUCCESS, 0 failures, including
  `ExplanationApiIT` and `TenantLifecycleApiIT`. Report the test total from the reactor summary.

- [ ] **Step 6: Commit.**

```bash
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/AiConfiguration.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ExplanationConfiguration.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/LifecycleConfiguration.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ReviewConfiguration.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ScanConfiguration.java
git add platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/WorkerConfiguration.java
git add platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionConfiguration.java
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/MetadataServerToken.java
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifier.java
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifier.java
git commit -m "Take every production clock from the microsecond SystemClock"
```

---

### Task 3 (amendment, human-approved 2026-12-16 "Yes"): `TenantDeletionIT` uses a microsecond `NOW`

Added after CI run 49894389488 (`969b398`) failed `TenantDeletionIT.DATA15_DATA26_TEST13_deletionPurgesAndReports:204`:
expected `...48.594210Z`, got `...48.594211Z`. The test's `static final Instant NOW = Instant.now()` carries nanoseconds on
Linux; pgjdbc rounds them to the nearest microsecond, while the test expects truncation, so it fails whenever the
sub-microsecond part is 500 ns or more. Production is unaffected (`SystemClock` values have no sub-microsecond part).
This is a test-code change, a narrow exception to the spec's "test code unchanged".

**Files:**
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/TenantDeletionIT.java` (`NOW`, one import)

- [x] **Step 1:** `static final Instant NOW = SystemClock.utc().instant();` with a two-line comment saying why, and `import io.github.mjh5153.comply.shared.domain.SystemClock;`.
- [x] **Step 2:** Run `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='TenantDeletionIT' -Dtest='none' -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Expected: TenantDeletionIT passes. (macOS cannot show the flake; Linux CI is the proof.)
- [x] **Step 3:** Commit: `Give TenantDeletionIT a microsecond NOW so pgjdbc rounding cannot flake it`.

`JdbcExplanationStoreIT` also has a nanosecond `NOW` but never compares a stored time to it exactly, so it stays.

---

### Task 4 (amendment, human-approved 2026-12-16 "Start SystemClock fix"): `SystemClock.millis()` must work

The first automatic dev deploy (CI run 49917413271, `e6636ce`, revision `comply-api-00012-47h`) broke every scheduler
call (`/internal/outbox/drain` 500 from 22:19 UTC) with `java.lang.ArithmeticException: / by zero at
java.time.Clock$TickClock.millis` from `GoogleOidcVerifier.check:130`. In Java 17, `Clock.tick(base, 1 µs).millis()`
divides by the tick in whole milliseconds, which is 0. `GoogleOidcVerifier` and `IdentityPlatformVerifier` call
`clock.millis()` (lines 71/130 and 88/149), so scheduler auth and tenant sign-in both fail. Task 1's test checked only
`instant()`, and the verifier tests build `Clock.systemUTC()` themselves, so no test ran the production clock's `millis()`.

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/SystemClock.java`
- Modify: `platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/SystemClockTest.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifierTest.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifierTest.java`

- [ ] **Step 1: Failing tests.**
  - In `SystemClockTest`, add:

```java
    @Test
    @Tag("SEC-06")
    void SEC06_theProductionClockAnswersEveryClockMethodNotOnlyInstant() {
        Clock clock = SystemClock.utc();

        long before = System.currentTimeMillis();
        long millis = clock.millis();
        long after = System.currentTimeMillis();
        assertThat(millis).isBetween(before, after);
        assertThat(clock.instant().toEpochMilli()).isCloseTo(System.currentTimeMillis(), within(1_000L));
        assertThat(clock.withZone(ZoneOffset.UTC)).isSameAs(clock);
        Clock paris = clock.withZone(java.time.ZoneId.of("Europe/Paris"));
        assertThat(paris.getZone()).isEqualTo(java.time.ZoneId.of("Europe/Paris"));
        assertThat(paris.instant().getNano() % 1_000).isZero();
        assertThat(paris.millis()).isPositive();
    }
```

  - In `GoogleOidcVerifierTest` and `IdentityPlatformVerifierTest`, build the class-level `verifier` with
    `SystemClock.utc()` instead of `Clock.systemUTC()` (import `io.github.mjh5153.comply.shared.domain.SystemClock`;
    remove the `java.time.Clock` import only if unused). The other `Clock.systemUTC()` uses in those files stay.
  - Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='SystemClockTest,GoogleOidcVerifierTest,IdentityPlatformVerifierTest' -Dsurefire.failIfNoSpecifiedTests=false`.
    Expected RED: `ArithmeticException: / by zero` from `TickClock.millis` in the new test and in the verifier tests.

- [ ] **Step 2: Fix `SystemClock`.** Replace `Clock.tick` with a private nested clock:

```java
public final class SystemClock {

    private static final Clock UTC = new MicrosecondClock(Clock.systemUTC());

    private SystemClock() {
    }

    public static Clock utc() {
        return UTC;
    }

    /**
     * Truncates {@link #instant()} to whole microseconds and reads {@link #millis()} from the base clock. Not
     * {@code Clock.tick(base, 1 µs)}: in Java 17 its {@code millis()} divides by the tick in whole milliseconds (0) and
     * throws {@code ArithmeticException}.
     */
    private static final class MicrosecondClock extends Clock {
        private final Clock base;

        MicrosecondClock(Clock base) {
            this.base = base;
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return zone.equals(base.getZone()) ? this : new MicrosecondClock(base.withZone(zone));
        }

        @Override
        public long millis() {
            return base.millis();
        }

        @Override
        public Instant instant() {
            return base.instant().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof MicrosecondClock that && base.equals(that.base);
        }

        @Override
        public int hashCode() {
            return base.hashCode() ^ 0x4d494352;
        }

        @Override
        public String toString() {
            return "MicrosecondClock[" + base + "]";
        }
    }
}
```

  Update the class Javadoc to name the Java 17 `TickClock.millis()` trap. Imports: `java.time.Clock`, `java.time.Instant`,
  `java.time.ZoneId`, `java.time.temporal.ChronoUnit` (drop `Duration`). The ArchUnit rule still allows only
  `SystemClock` to call `Clock.systemUTC()`; a nested class belongs to it — check `ArchitectureTest` still passes
  (`doNotBelongToAnyOf(SystemClock.class)` covers nested classes; if not, widen it to the nested class too).

- [ ] **Step 3: GREEN.** Same command: all pass. Then `-pl comply-traceability-check -am test -Dtest='ArchitectureTest'`.

- [ ] **Step 4: Full build.** `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-5` → BUILD SUCCESS.

- [ ] **Step 5: Commit:** `Keep SystemClock.millis() working: truncate instant() instead of Clock.tick`.

---

## After the tasks

1. Final whole-branch review over `bba2325..HEAD`.
2. Fast-forward the local `platform` branch: `git branch -f platform <final sha>` (D3).
3. Stop. Pushing `platform` (which runs Linux CI, the decisive proof, and then the `images` job) needs the human's approval.
