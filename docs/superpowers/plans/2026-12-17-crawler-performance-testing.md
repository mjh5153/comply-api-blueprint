# Crawler performance testing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- A test-only Maven module, `platform/comply-crawler-perf`, runs the real ingestion job against a fake origin with
  N synthetic sources, measures it, audits politeness, and writes Bencher Metric Format JSON.
- A weekly and on-demand workflow, `.github/workflows/crawler-perf.yml`, runs the scenarios in a 1 CPU / 1 GiB
  container and uploads results to Bencher.
- A 5-source smoke scenario runs inside the existing `platform` CI job on every push.
- Nothing leaves this machine during implementation: no push, no `gcloud`, no `terraform`, no Bencher call.

**Architecture:**
- Orchestrator (uncapped JVM): starts Postgres (`PostgresTestDatabase`), fake GCS and a WireMock container through
  Testcontainers; generates the source registry; stubs the origin; launches the crawler child; audits the WireMock
  journal; queries `comply.source_check`; writes `results.json`.
- Crawler child (separate JVM; in CI a `eclipse-temurin` container with `--cpus=1 --memory=1g --network=host`):
  `ComplyIngestionApplication` plus `PerfBeans`, which swaps only the network, registry, raw store, clock offset,
  sleeper (recording) and meter registry. Production code does not change.
- All harness code lives in `src/test/java`, so the module has no main artifact that anything could ship.

**Tech Stack:** Java 17, Spring Boot 3.5.16, JUnit 5 + AssertJ, Testcontainers, WireMock 3.13.2 (`wiremock-standalone`
client, `wiremock/wiremock:3.13.2` container), okhttp-tls (`HeldCertificate`), Jackson YAML, GitHub Actions,
Bencher CLI (`bencherdev/bencher@v0.6.20`).

**Specs:**
- This work: `docs/superpowers/specs/2026-12-17-crawler-performance-testing-design.md`, approved 2026-12-17 ("Looks
  good, continue to write implementation plan", on 9558760).
- Context: `docs/runbooks/ingestion.md` (failure classes), umbrella spec Appendix A (requirements register).

**Status:** Waiting for Gate B.

## Decisions for Gate B

1. **D1: no production change to the registry loader.** The spec said the loader "gets a second entry point (load
   from a directory)". `SourceRegistryLoader.fromYaml(Map<String,String>)` is already public, so the harness reads
   the generated directory itself and calls it. Production code stays untouched.
2. **D2: politeness wait = recorded sleeper time.** `PerfBeans` wraps `Sleeper.system()` in a `RecordingSleeper`.
   `HostRateLimiter` and the fetcher's retry backoff both sleep through it, so `politeness-wait` is "time the crawler
   slept", which equals politeness wait when there are no retries. No new production meter, and the fetcher is not
   rebuilt.
3. **D3: `time_to_first_byte_p95` becomes `origin-serve-time` p95**, read from WireMock's request journal
   (`timing.totalTime`, server side, injected delays included). The journal does not see the client's connect time.
4. **D4: targets are checked by the harness; Bencher gates on two counts and one trend.** Bencher thresholds apply to
   a measure across every benchmark on a branch and testbed, so a static 600 s limit would wrongly fail the 2× and
   10× runs. The harness checks each scenario's own targets (run seconds, RSS, expected failure classes) and reports
   `target-breaches`. Bencher thresholds: `target-breaches` static ≤ 0, `politeness-violations` static ≤ 0,
   `fetch-latency` p95 percentage +0.20 against the previous run (max sample size 1).
5. **D5: secret name `BENCHER_API_KEY`** (not `BENCHER_API_TOKEN`). Bencher's `--token` is deprecated in favour of
   `--key` / `BENCHER_API_KEY`. Bencher project slug: `comply-crawler`; the human creates it.
6. **D6: big-artifact sizes 45 MiB and 60 MiB.** `FetchLimits.production()` refuses bodies over 50 MiB compressed, so
   "50 MB" would sit exactly on the limit. 45 MiB must succeed; 60 MiB must be refused (`LIMIT_EXCEEDED`).
7. **D7: warm runs are primed at 60 requests/minute.** A warm scenario first runs the crawler once, untimed, with
   the clock offset one day back and every source at `maxRequestsPerMinute: 60` (the registry maximum), so the
   timed run sees stored validators and amendment dates. The registry hash is only recorded, never compared
   (`CheckSource`), so the faster priming registry does not change the timed run.
8. **D8: weekly duration is about 2.5 hours, not 45 minutes.** At 6 requests/minute, a warm eCFR-like source spends
   20 s in politeness waits, so `load-warm-10x` (500 sources, 200 eCFR-like) needs about 67 minutes and will hit its
   cap. Caps: 900 s for 50-source scenarios, 2700 s for 100/500, 2700 s per ramp step. The ramp stops at the first
   broken limit, which the estimate puts at 100 cold sources (about 34 min, over the 1800 s job limit).
9. **D9: the image check becomes a reactor check.** The module has no `src/main`, and `ReactorStructureTest` asserts
   that no other module's pom names it. Images are built only from `comply-api`, `comply-scan-worker` and
   `comply-ingestion`, so it cannot reach an image.
10. **D10: container mode is proven in CI only.** `--network=host` does not reach Testcontainers ports on Docker
    Desktop for Mac. Local runs and the smoke IT use process mode. Container mode first runs in the manual
    `workflow_dispatch` after the push (rollout step 2).
11. **D11: new phase `PERF-1`** after P5b in `Phase.ORDER`, with a `DEC-PERF-ORDER` row. PERF-01, -02 and -05 are
    `C` (the workflow configures the gate; CiWorkflowTest checks it). PERF-03, -04, -06 and -07 are `T`. Rows start
    `PLANNED` and turn `IMPLEMENTED` in Task 8.
12. **D12: `TraceabilityIT` is proven by CI, not locally.** It needs every module's fresh test reports, which means
    a full reactor `verify`; on the 8 GB Mac that run was killed twice on 2026-12-17, and a partial run reports
    "NOT RUN". Locally each task runs its own module's tests and the traceability unit tests; the `platform` CI job
    after the push runs `TraceabilityIT` on everything.

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.** Test methods start with their IDs without hyphens and carry one `@Tag` per ID
  (traceability rules 4 and 5). Every test method in the new module needs an ID prefix.
- **Package:** `io.github.mjh5153.comply.perf`, all under `platform/comply-crawler-perf/src/test/java`. No
  `src/main` in the module.
- **Exact values:**
  - synthetic host: `src-NNN.perf.invalid` (three digits, from `src-000`); certificate SAN `*.perf.invalid`
  - DNS answer for every host: `203.0.113.10` (`TlsUpstreams.TEST_ADDRESS`)
  - default mix: `ecfrShare: 0.4`, `sourcesPerHost: 2`, `maxRequestsPerMinute: 6`, `changedShare: 0.05`
  - targets: `runSeconds: 600`, `rssMiB: 768` (50-source scenarios); `rssMiB: 768` (big-artifact)
  - caps: 900 s (50 sources), 2700 s (100, 500, each ramp step), 300 s (smoke)
  - ramp: `[50, 100, 200, 400, 800]`
  - big-artifact: 45 MiB (must succeed), 60 MiB (must fail `LIMIT_EXCEEDED`)
  - fault-mix: `slowShare: 0.10` (8000 ms delay), `rateLimitedShare: 0.05` (429, `Retry-After: 2`),
    `serverErrorShare: 0.05` (503), `hangShare: 0.02` (70000 ms delay), `offAllowRedirects: 1`
  - container: `eclipse-temurin:17-jre@sha256:7b3f930567d8ba7b2abb76dda6a57a4ee8d626e561358e59913dd10a86284acf`,
    `NanoCPUs 1000000000`, memory and swap `1073741824`, network mode `host`, JVM `-XX:MaxRAMPercentage=75`
  - origin container: `wiremock/wiremock:3.13.2`; fake GCS: `fsouza/fake-gcs-server:1.56.1`
  - Bencher: `bencherdev/bencher@v0.6.20`, project `comply-crawler`, testbed `gha-ubuntu-1cpu-1g`, adapter `json`,
    secret `BENCHER_API_KEY`
  - schedule: `cron: '0 6 * * 0'`
- **Image names in test code** follow the existing tests (no `mirror.gcr.io/` prefix; CI adds it through
  `TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX`).
- **Unchanged:** every file under `platform/*/src/main`, `.github/workflows/ci.yml` (the smoke IT joins the
  existing `platform` job through the reactor), Terraform, the root `pom.xml`, `Dockerfile`s.

### Safety

- **Cloud and GitHub.** No `gcloud`, no `terraform`, no GCP authentication, no `gh` writes, no Bencher calls, no
  secrets.
- **Network.** Child JVMs always get `-Djdk.net.hosts.file=<platform>/test-hosts.txt`. No real host name appears in
  generated registries or stubs.
- **Git.** No push. No change to `main`. Stage by explicit path. No amend, rebase or squash. No attribution lines.

### Commands

Maven and Docker need the Bash sandbox disabled. Docker: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock`.

- Perf unit tests: `./platform/mvnw -B -f platform/pom.xml -pl comply-crawler-perf -am test -Dsurefire.failIfNoSpecifiedTests=false`
- Perf ITs: `./platform/mvnw -B -f platform/pom.xml -pl comply-crawler-perf -am verify -Dsurefire.failIfNoSpecifiedTests=false`
- Traceability unit tests: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='RegisterRulesTest,ReactorStructureTest,LiveHostIsolationTest,CiWorkflowTest' -Dsurefire.failIfNoSpecifiedTests=false`
- The Mac has 8 GB: never run the full `verify` while Docker containers from another run are up.

---

### Task 1: Register the PERF phase and requirements

**Files:**
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/SpecRegister.java` (`isAttemptedRow`)
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (Appendix A, after the RGW table)
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java`

**Interfaces:**
- Produces: phase `PERF-1` (ranks after `P5b`); register rows `PERF-01`..`PERF-07`, `DEC-PERF-ORDER`.

- [ ] **Step 1: Write the failing test.** Add to `RegisterRulesTest`:

```java
    @Test
    @Tag("DEC-PERF-ORDER")
    @Implements({"DEC-PERF-ORDER"})
    void DECPERFORDER_perfSliceRanksAfterP5b() {
        assertThat(Phase.rank("P5b")).isLessThan(Phase.rank("PERF-1"));
        assertThat(Phase.isDue("PERF-1", "P5b")).isFalse();
        assertThat(Phase.isDue("P5b", "PERF-1")).isTrue();
        for (String bad : List.of("PERF", "PERF-0", "PERF-2", "perf-1")) {
            assertThatThrownBy(() -> Phase.rank(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        // A PERF row with a broken ID is reported as malformed, not silently skipped.
        assertThat(SpecRegister.parse("| PERF 99 | PERF-1 | (session decision) | PERF | T | PLANNED |\n")
                .malformedLines()).hasSize(1);
    }
```

- [ ] **Step 2: Run it and watch it fail.** Traceability unit tests command. Expected: `invalid phase: PERF-1`.

- [ ] **Step 3: Change `Phase.java`.** Append `"PERF-1"` after `"P5b"` in `ORDER`, add `"DEC-PERF-ORDER"` to the
  class's `@Implements`, and add to the Javadoc: `PERF-1 (DEC-PERF-ORDER) ranks after P5b: crawler performance testing.`

- [ ] **Step 4: Change `SpecRegister.isAttemptedRow`.** The regex `"P[0-5]\\+?|RGW-[1-6]"` becomes
  `"P[0-5]\\+?|RGW-[1-6]|PERF-1"`.

- [ ] **Step 5: Add the register rows.** After the RGW table in Appendix A, add:

```markdown
Rows with spec § `PERF` are from `docs/superpowers/specs/2026-12-17-crawler-performance-testing-design.md`
("Testing").

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| PERF-01 | PERF-1 | (session decision) | PERF | C | PLANNED |
| PERF-02 | PERF-1 | (session decision) | PERF | C | PLANNED |
| PERF-03 | PERF-1 | (session decision) | PERF | T | PLANNED |
| PERF-04 | PERF-1 | (session decision) | PERF | T | PLANNED |
| PERF-05 | PERF-1 | (session decision) | PERF | C | PLANNED |
| PERF-06 | PERF-1 | (session decision) | PERF | T | PLANNED |
| PERF-07 | PERF-1 | (session decision) | PERF | T | PLANNED |
| DEC-PERF-ORDER | PERF-1 | (session decision) | 16, PERF | T | IMPLEMENTED |
```

- [ ] **Step 6: Run and watch it pass.** Traceability unit tests command: all pass. `TraceabilityIT` is proven by
  CI (D12): rule 7 does not apply, because `PERF-1` is not due at P1, and this plan names every PERF ID.

- [ ] **Step 7: Commit.**

```bash
git add platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/SpecRegister.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Register the PERF-1 phase and the crawler performance requirements"
```

---

### Task 2: Test-only module, scenarios and the registry generator

**Files:**
- Create: `platform/comply-crawler-perf/pom.xml`
- Modify: `platform/pom.xml` (`<module>comply-crawler-perf</module>` after `comply-scan-worker`)
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Scenario.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/SyntheticSource.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RegistryGenerator.java`
- Create: `platform/comply-crawler-perf/src/test/resources/scenarios/smoke.yaml`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RegistryGeneratorTest.java`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReactorStructureTest.java`

**Interfaces:**
- Produces:
  - `record Scenario(String name, int sources, double ecfrShare, int sourcesPerHost, int maxRequestsPerMinute, double changedShare, boolean cold, Faults faults, Integer bigArtifactMiB, Integer oversizeArtifactMiB, List<Integer> ramp, int capSeconds, Targets targets, boolean report)`
    with nested `record Faults(double slowShare, double rateLimitedShare, double serverErrorShare, double hangShare, int offAllowRedirects)`
    (`Faults.NONE`), `record Targets(Integer runSeconds, Integer rssMiB)` (`Targets.NONE`),
    `static Scenario load(String name)` (classpath `scenarios/<name>.yaml`), `Scenario withSources(int n)`.
  - `enum SourceKind { ECFR, OSCAL }`; `record SyntheticSource(String sourceId, SourceKind kind, String host, int index)`.
  - `RegistryGenerator`: `static List<SyntheticSource> sources(Scenario s, String runTag)`;
    `static Map<String,String> files(List<SyntheticSource> sources, int maxRequestsPerMinute)` (file name → YAML).

- [ ] **Step 1: Create the module pom.**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.github.mjh5153.comply</groupId>
        <artifactId>comply-platform</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>comply-crawler-perf</artifactId>
    <name>comply-crawler-perf</name>

    <!-- implements: PERF-07 -->
    <!-- Test-only: all code is under src/test/java, so this module has nothing to ship (PERF-07). -->
    <properties>
        <jar.skipIfEmpty>true</jar.skipIfEmpty>
        <maven.install.skip>true</maven.install.skip>
    </properties>

    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-ingestion</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
            <type>test-jar</type>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.wiremock</groupId>
            <artifactId>wiremock-standalone</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>com.squareup.okhttp3</groupId>
            <artifactId>okhttp-tls</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.testcontainers</groupId>
            <artifactId>postgresql</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <!-- The crawler child JVM runs on exactly this test classpath. -->
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-dependency-plugin</artifactId>
                <executions>
                    <execution>
                        <id>perf-classpath</id>
                        <phase>generate-test-resources</phase>
                        <goals><goal>build-classpath</goal></goals>
                        <configuration>
                            <includeScope>test</includeScope>
                            <outputFile>${project.build.directory}/perf-classpath.txt</outputFile>
                        </configuration>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
</project>
```

  If `comply-ingestion`'s version is not managed in the parent's `dependencyManagement`, add
  `<version>${project.version}</version>` to that dependency. Add the module to `platform/pom.xml` after
  `comply-scan-worker` (before `comply-traceability-check`, which reads every module's test reports).

- [ ] **Step 2: Write the failing reactor tests.** In `ReactorStructureTest`, add `"comply-crawler-perf"` to
  `APPROVED_MODULES` between `comply-scan-worker` and `comply-traceability-check`, and add:

```java
    @Test
    @Tag("PERF-07")
    void PERF07_thePerfHarnessIsTestOnlyAndNoModuleDependsOnIt() throws Exception {
        Path platform = RepoPaths.platformRoot();
        assertThat(platform.resolve("comply-crawler-perf/src/test/java")).isDirectory();
        assertThat(platform.resolve("comply-crawler-perf/src/main")).doesNotExist();
        for (String module : APPROVED_MODULES) {
            if (module.equals("comply-crawler-perf")) {
                continue;
            }
            assertThat(Files.readString(platform.resolve(module).resolve("pom.xml")))
                    .as(module).doesNotContain("<artifactId>comply-crawler-perf</artifactId>");
        }
    }
```

- [ ] **Step 3: Write the failing generator test.** `RegistryGeneratorTest`:

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class RegistryGeneratorTest {

    @Test
    @Tag("PERF-07")
    void PERF07_generatedSourcesUseOnlyReservedHostsAndLoadThroughTheRealLoader() {
        Scenario fifty = new Scenario("fifty", 50, 0.4, 2, 6, 0.05, false, null, null, null, List.of(), 900, null,
                true);
        List<SyntheticSource> sources = RegistryGenerator.sources(fifty, "t1");
        Map<String, String> files = RegistryGenerator.files(sources, 6);

        SourceRegistry registry = SourceRegistryLoader.fromYaml(files);

        assertThat(registry.enabled()).hasSize(50);
        assertThat(sources).allSatisfy(s -> assertThat(s.host()).matches("src-\\d{3}\\.perf\\.invalid"));
        assertThat(files.values()).noneMatch(yaml -> yaml.contains("ecfr.gov") || yaml.contains("githubusercontent"));
        assertThat(sources.stream().filter(s -> s.kind() == SourceKind.ECFR)).hasSize(20);
        assertThat(sources.stream().map(SyntheticSource::host).distinct()).hasSize(25);
        assertThat(registry.enabled()).extracting(SourceDefinition::maxRequestsPerMinute).containsOnly(6);
    }

    @Test
    @Tag("PERF-07")
    void PERF07_runTagsKeepSourceIdsUniqueAcrossRuns() {
        Scenario five = Scenario.load("smoke");
        assertThat(RegistryGenerator.sources(five, "a").get(0).sourceId())
                .isNotEqualTo(RegistryGenerator.sources(five, "b").get(0).sourceId());
    }
}
```

- [ ] **Step 4: Run and watch them fail.** Perf unit tests command, then the traceability unit tests command:
  compile errors and the reactor test failing.

- [ ] **Step 5: Write `Scenario.java`.**

```java
package io.github.mjh5153.comply.perf;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** One scenario file from src/test/resources/scenarios; a bad file fails before any timing starts. */
public record Scenario(String name, int sources, double ecfrShare, int sourcesPerHost, int maxRequestsPerMinute,
        double changedShare, boolean cold, Faults faults, Integer bigArtifactMiB, Integer oversizeArtifactMiB,
        List<Integer> ramp, int capSeconds, Targets targets, boolean report) {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public record Faults(double slowShare, double rateLimitedShare, double serverErrorShare, double hangShare,
            int offAllowRedirects) {
        public static final Faults NONE = new Faults(0, 0, 0, 0, 0);
    }

    public record Targets(Integer runSeconds, Integer rssMiB) {
        public static final Targets NONE = new Targets(null, null);
    }

    public Scenario {
        if (name == null || !name.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("scenario name must be lower-case kebab: " + name);
        }
        if (sources < 1 || sourcesPerHost < 1 || capSeconds < 1) {
            throw new IllegalArgumentException(name + ": sources, sourcesPerHost and capSeconds must be positive");
        }
        if (maxRequestsPerMinute < 1 || maxRequestsPerMinute > 60) {
            throw new IllegalArgumentException(name + ": maxRequestsPerMinute must be 1..60 (registry rule)");
        }
        if (ecfrShare < 0 || ecfrShare > 1 || changedShare < 0 || changedShare > 1) {
            throw new IllegalArgumentException(name + ": shares must be between 0 and 1");
        }
        faults = faults == null ? Faults.NONE : faults;
        targets = targets == null ? Targets.NONE : targets;
        ramp = ramp == null ? List.of() : List.copyOf(ramp);
    }

    public static Scenario load(String name) {
        try (InputStream in = Scenario.class.getResourceAsStream("/scenarios/" + name + ".yaml")) {
            if (in == null) {
                throw new IllegalArgumentException("no scenario file scenarios/" + name + ".yaml");
            }
            Scenario scenario = YAML.readValue(in, Scenario.class);
            if (!scenario.name().equals(name)) {
                throw new IllegalArgumentException("scenarios/" + name + ".yaml declares name " + scenario.name());
            }
            return scenario;
        } catch (IOException e) {
            throw new IllegalArgumentException("invalid scenario " + name + ": " + e.getMessage(), e);
        }
    }

    public Scenario withSources(int n) {
        return new Scenario(name, n, ecfrShare, sourcesPerHost, maxRequestsPerMinute, changedShare, cold, faults,
                bigArtifactMiB, oversizeArtifactMiB, ramp, capSeconds, targets, report);
    }
}
```

- [ ] **Step 6: Write `SyntheticSource.java` and `RegistryGenerator.java`.**

```java
package io.github.mjh5153.comply.perf;

public record SyntheticSource(String sourceId, SourceKind kind, String host, int index) {
}
```

```java
package io.github.mjh5153.comply.perf;

/** Shape of a synthetic source: eCFR-like (three versioned parts) or OSCAL-like (one catalog). */
public enum SourceKind { ECFR, OSCAL }
```

```java
package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a scenario into source files the real SourceRegistryLoader accepts. The templates are the production
 * registry files (on the classpath from comply-ingestion), with the host, URIs, rate and source id rewritten, so the
 * synthetic sources stay in step with the real ones. Hosts are under the reserved .invalid domain (PERF-07).
 */
public final class RegistryGenerator {
    static final String ECFR_TEMPLATE = "sources/ecfr-title45-hipaa.yaml";
    static final String OSCAL_TEMPLATE = "sources/nist-sp-800-53-r5-oscal.yaml";

    private RegistryGenerator() {
    }

    public static List<SyntheticSource> sources(Scenario scenario, String runTag) {
        if (!runTag.matches("[a-z0-9]+")) {
            throw new IllegalArgumentException("run tag must be lower-case alphanumeric");
        }
        int ecfr = (int) Math.round(scenario.sources() * scenario.ecfrShare());
        List<SyntheticSource> out = new ArrayList<>();
        for (int i = 0; i < scenario.sources(); i++) {
            SourceKind kind = i < ecfr ? SourceKind.ECFR : SourceKind.OSCAL;
            String host = String.format("src-%03d.perf.invalid", i / scenario.sourcesPerHost());
            String id = String.format("perf-%s-%s-%04d", runTag, kind.name().toLowerCase(), i);
            out.add(new SyntheticSource(id, kind, host, i));
        }
        return List.copyOf(out);
    }

    public static Map<String, String> files(List<SyntheticSource> sources, int maxRequestsPerMinute) {
        String ecfr = classpath(ECFR_TEMPLATE);
        String oscal = classpath(OSCAL_TEMPLATE);
        Map<String, String> files = new LinkedHashMap<>();
        for (SyntheticSource s : sources) {
            String yaml = (s.kind() == SourceKind.ECFR ? ecfr : oscal)
                    .replace("www.ecfr.gov", s.host())
                    .replace("raw.githubusercontent.com", s.host())
                    .replaceFirst("(?m)^sourceId: .*$", "sourceId: " + s.sourceId())
                    .replaceFirst("(?m)^maxRequestsPerMinute: .*$", "maxRequestsPerMinute: " + maxRequestsPerMinute);
            if (yaml.contains("ecfr.gov") || yaml.contains("githubusercontent")) {
                throw new IllegalStateException("template still names a real host: " + s.sourceId());
            }
            files.put(s.sourceId() + ".yaml", yaml);
        }
        return files;
    }

    static String classpath(String path) {
        try (InputStream in = RegistryGenerator.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing template " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
```

- [ ] **Step 7: Write `scenarios/smoke.yaml`.**

```yaml
# Every push: 5 sources, one per host, fast rate, warm. Not reported to Bencher.
name: smoke
sources: 5
ecfrShare: 0.4
sourcesPerHost: 1
maxRequestsPerMinute: 60
changedShare: 0.2
cold: false
capSeconds: 300
report: false
```

- [ ] **Step 8: Run and watch them pass.** Perf unit tests command, then traceability unit tests command: all pass.

- [ ] **Step 9: Commit.**

```bash
git add platform/pom.xml platform/comply-crawler-perf/pom.xml platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Scenario.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/SyntheticSource.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/SourceKind.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RegistryGenerator.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RegistryGeneratorTest.java platform/comply-crawler-perf/src/test/resources/scenarios/smoke.yaml platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReactorStructureTest.java
git commit -m "Add the test-only crawler perf module with scenarios and a synthetic registry generator"
```

---

### Task 3: The fake origin

**Files:**
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/OriginPlan.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfCertificates.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfNetwork.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfOrigin.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/OriginPlanTest.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfOriginIT.java`

**Interfaces:**
- Consumes: `Scenario`, `SyntheticSource`, `SourceKind` (Task 2).
- Produces:
  - `enum Fault { NONE, SLOW, RATE_LIMITED, SERVER_ERROR, HANG, OFF_ALLOW_REDIRECT, BIG, OVERSIZE }`
  - `OriginPlan`: `static OriginPlan of(Scenario s, List<SyntheticSource> sources)`; `Fault fault(SyntheticSource s)`;
    `boolean changed(SyntheticSource s)`; `List<MappingBuilder> stubs(Epoch epoch)` with `enum Epoch { PRIME, TIMED }`;
    `Map<String, Long> minIntervalMillisByHost(int maxRequestsPerMinute)`.
  - `PerfCertificates`: `static PerfCertificates create()`; `Path keystore()`; `String keystorePassword()`;
    `X509Certificate root()`; `Path writeRootPem(Path dir)`.
  - `PerfNetwork`: `static FetcherNetwork forOrigin(int httpsPort, X509Certificate root)`.
  - `PerfOrigin implements AutoCloseable`: `static PerfOrigin start(PerfCertificates certs)`; `int httpsPort()`;
    `void stub(List<MappingBuilder> stubs)` (resets mappings and journal first); `List<OriginRequest> journal()`;
    `record OriginRequest(String host, String path, long startedAtMillis, long totalMillis, int status)`.

- [ ] **Step 1: Write the failing plan test.** `OriginPlanTest`:

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class OriginPlanTest {
    static final Scenario FAULTS = new Scenario("fault-mix", 50, 0.4, 2, 6, 0.05, false,
            new Scenario.Faults(0.10, 0.05, 0.05, 0.02, 1), null, null, List.of(), 900, null, true);

    @Test
    @Tag("PERF-04")
    void PERF04_faultsAreAssignedPerHostDeterministicallyAndRoundedUp() {
        List<SyntheticSource> sources = RegistryGenerator.sources(FAULTS, "p");
        OriginPlan plan = OriginPlan.of(FAULTS, sources);

        Map<Fault, Long> hostsByFault = sources.stream().collect(java.util.stream.Collectors.groupingBy(
                plan::fault, java.util.stream.Collectors.mapping(SyntheticSource::host,
                        java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.toSet(),
                                s -> (long) s.size()))));
        // 25 hosts: ceil(2.5)=3 slow, ceil(1.25)=2 rate-limited, 2 server-error, ceil(0.5)=1 hang, 1 redirect.
        assertThat(hostsByFault).containsEntry(Fault.SLOW, 3L).containsEntry(Fault.RATE_LIMITED, 2L)
                .containsEntry(Fault.SERVER_ERROR, 2L).containsEntry(Fault.HANG, 1L)
                .containsEntry(Fault.OFF_ALLOW_REDIRECT, 1L).containsEntry(Fault.NONE, 16L);
        assertThat(OriginPlan.of(FAULTS, sources).fault(sources.get(7))).isEqualTo(plan.fault(sources.get(7)));
    }

    @Test
    @Tag("PERF-03")
    void PERF03_minimumIntervalPerHostFollowsTheRegistryRate() {
        List<SyntheticSource> sources = RegistryGenerator.sources(FAULTS, "p");
        assertThat(OriginPlan.of(FAULTS, sources).minIntervalMillisByHost(6))
                .hasSize(25).containsEntry("src-000.perf.invalid", 10_000L);
    }

    @Test
    @Tag("PERF-04")
    void PERF04_warmRunsChangeOnlyTheChangedShareAndColdRunsChangeEverything() {
        List<SyntheticSource> sources = RegistryGenerator.sources(FAULTS, "p");
        assertThat(sources.stream().filter(OriginPlan.of(FAULTS, sources)::changed)).hasSize(3);
        Scenario cold = new Scenario("load-cold-1x", 50, 0.4, 2, 6, 0.05, true, null, null, null, List.of(), 900,
                null, true);
        assertThat(OriginPlan.of(cold, sources).stubs(OriginPlan.Epoch.TIMED)).isNotEmpty();
        assertThat(sources.stream().filter(OriginPlan.of(cold, sources)::changed)).hasSize(50);
    }
}
```

- [ ] **Step 2: Run and watch it fail.** Perf unit tests command: compile errors.

- [ ] **Step 3: Write `Fault.java` and `OriginPlan.java`.** Fault assignment: sort the distinct hosts; take
  `ceil(share × hosts)` hosts in this order: SLOW, RATE_LIMITED, SERVER_ERROR, HANG, then `offAllowRedirects`
  hosts for OFF_ALLOW_REDIRECT; the rest NONE. BIG and OVERSIZE apply when `bigArtifactMiB` / `oversizeArtifactMiB`
  are set: the first OSCAL source gets BIG, the second OVERSIZE. Changed: in a cold scenario every source; otherwise
  the first `ceil(changedShare × sources)` sources by index.

```java
package io.github.mjh5153.comply.perf;

public enum Fault { NONE, SLOW, RATE_LIMITED, SERVER_ERROR, HANG, OFF_ALLOW_REDIRECT, BIG, OVERSIZE }
```

```java
package io.github.mjh5153.comply.perf;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * What the fake origin answers, per synthetic source and epoch. PRIME is the untimed run that stores validators;
 * TIMED is the measured run. Bodies are the normalizer fixtures from the adapters test-jar, made unique per source
 * and epoch with trailing whitespace that every parser skips.
 */
public final class OriginPlan {
    public enum Epoch { PRIME, TIMED }

    static final String OSCAL_PATH =
            "/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json";
    static final String VERSIONS_PATH = "/api/versioner/v1/versions/title-45.json";
    static final List<String> PARTS = List.of("160", "162", "164");
    static final String PRIME_DATE = "2026-10-01";
    static final String CHANGED_DATE = "2026-11-19";

    private final Scenario scenario;
    private final List<SyntheticSource> sources;
    private final Map<String, Fault> faultByHost = new HashMap<>();
    private final Map<String, Fault> faultBySource = new HashMap<>();

    private OriginPlan(Scenario scenario, List<SyntheticSource> sources) {
        this.scenario = scenario;
        this.sources = List.copyOf(sources);
        List<String> hosts = new ArrayList<>(new TreeSet<>(sources.stream().map(SyntheticSource::host).toList()));
        int next = 0;
        Scenario.Faults f = scenario.faults();
        next = assign(hosts, next, f.slowShare(), Fault.SLOW);
        next = assign(hosts, next, f.rateLimitedShare(), Fault.RATE_LIMITED);
        next = assign(hosts, next, f.serverErrorShare(), Fault.SERVER_ERROR);
        next = assign(hosts, next, f.hangShare(), Fault.HANG);
        for (int i = 0; i < f.offAllowRedirects() && next < hosts.size(); i++) {
            faultByHost.put(hosts.get(next++), Fault.OFF_ALLOW_REDIRECT);
        }
        List<SyntheticSource> oscal = sources.stream().filter(s -> s.kind() == SourceKind.OSCAL).toList();
        if (scenario.bigArtifactMiB() != null && !oscal.isEmpty()) {
            faultBySource.put(oscal.get(0).sourceId(), Fault.BIG);
        }
        if (scenario.oversizeArtifactMiB() != null && oscal.size() > 1) {
            faultBySource.put(oscal.get(1).sourceId(), Fault.OVERSIZE);
        }
    }

    private int assign(List<String> hosts, int from, double share, Fault fault) {
        int count = (int) Math.ceil(share * hosts.size());
        int i = from;
        for (; i < Math.min(hosts.size(), from + count); i++) {
            faultByHost.put(hosts.get(i), fault);
        }
        return i;
    }

    public static OriginPlan of(Scenario scenario, List<SyntheticSource> sources) {
        return new OriginPlan(scenario, sources);
    }

    public Fault fault(SyntheticSource s) {
        return faultBySource.getOrDefault(s.sourceId(), faultByHost.getOrDefault(s.host(), Fault.NONE));
    }

    public boolean changed(SyntheticSource s) {
        return scenario.cold() || s.index() < Math.ceil(scenario.changedShare() * scenario.sources());
    }

    public Map<String, Long> minIntervalMillisByHost(int maxRequestsPerMinute) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (SyntheticSource s : sources) {
            out.put(s.host(), 60_000L / maxRequestsPerMinute);
        }
        return out;
    }

    public List<MappingBuilder> stubs(Epoch epoch) {
        List<MappingBuilder> out = new ArrayList<>();
        for (SyntheticSource s : sources) {
            // Faults apply only to the timed run; priming must store a clean baseline.
            Fault fault = epoch == Epoch.TIMED ? fault(s) : Fault.NONE;
            boolean fresh = epoch == Epoch.PRIME || changed(s);
            String tag = s.sourceId() + "-" + (fresh ? epoch.name() : Epoch.PRIME.name());
            if (s.kind() == SourceKind.OSCAL) {
                out.add(oscal(s, fault, tag, epoch == Epoch.TIMED && !fresh));
            } else {
                String date = epoch == Epoch.TIMED && fresh && !scenario.cold() ? CHANGED_DATE : PRIME_DATE;
                for (String part : PARTS) {
                    out.add(get(urlPathEqualTo(VERSIONS_PATH)).withHost(equalTo(s.host()))
                            .withQueryParam("part", equalTo(part))
                            .willReturn(faulted(fault, s, aResponse().withStatus(200)
                                    .withHeader("Content-Type", "application/json")
                                    .withBody("{\"content_versions\": [], \"meta\": {\"title\": \"45\","
                                            + " \"latest_amendment_date\": \"" + date + "\"}}"))));
                    out.add(get(urlPathEqualTo("/api/versioner/v1/full/" + date + "/title-45.xml"))
                            .withHost(equalTo(s.host())).withQueryParam("part", equalTo(part))
                            .willReturn(faulted(fault, s, aResponse().withStatus(200)
                                    .withHeader("Content-Type", "application/xml")
                                    .withBody(unique(fixture("fixtures/normalize/ecfr/part-" + part + ".xml"),
                                            tag + part)))));
                }
            }
        }
        return out;
    }

    private MappingBuilder oscal(SyntheticSource s, Fault fault, String tag, boolean unchanged) {
        String etag = "\"" + tag + "\"";
        if (unchanged) {
            return get(urlPathEqualTo(OSCAL_PATH)).withHost(equalTo(s.host()))
                    .willReturn(faulted(fault, s, aResponse().withStatus(304).withHeader("ETag", etag)));
        }
        byte[] body = unique(fixture("fixtures/normalize/nist/catalog-excerpt.json"), tag);
        if (fault == Fault.BIG) {
            body = padTo(body, scenario.bigArtifactMiB());
        } else if (fault == Fault.OVERSIZE) {
            body = padTo(body, scenario.oversizeArtifactMiB());
        }
        return get(urlPathEqualTo(OSCAL_PATH)).withHost(equalTo(s.host()))
                .willReturn(faulted(fault, s, aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json").withHeader("ETag", etag).withBody(body)));
    }

    private ResponseDefinitionBuilder faulted(Fault fault, SyntheticSource s, ResponseDefinitionBuilder ok) {
        return switch (fault) {
            case SLOW -> ok.withFixedDelay(8_000);
            case RATE_LIMITED -> aResponse().withStatus(429).withHeader("Retry-After", "2");
            case SERVER_ERROR -> aResponse().withStatus(503);
            case HANG -> ok.withFixedDelay(70_000);
            case OFF_ALLOW_REDIRECT -> aResponse().withStatus(302)
                    .withHeader("Location", "https://outside.perf.invalid/elsewhere");
            case NONE, BIG, OVERSIZE -> ok;
        };
    }

    static byte[] fixture(String path) {
        try (InputStream in = OriginPlan.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + path + " (adapters test-jar)");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Appends whitespace encoding the tag's hash: every parser skips it, and each body hashes differently. */
    static byte[] unique(byte[] body, String tag) {
        StringBuilder ws = new StringBuilder("\n");
        for (char c : Integer.toBinaryString(tag.hashCode()).toCharArray()) {
            ws.append(c == '1' ? '\t' : ' ');
        }
        byte[] tail = ws.append('\n').toString().getBytes(StandardCharsets.US_ASCII);
        byte[] out = Arrays.copyOf(body, body.length + tail.length);
        System.arraycopy(tail, 0, out, body.length, tail.length);
        return out;
    }

    static byte[] padTo(byte[] body, int mebibytes) {
        int size = mebibytes * 1024 * 1024;
        byte[] out = Arrays.copyOf(body, Math.max(size, body.length));
        Arrays.fill(out, body.length, out.length, (byte) ' ');
        return out;
    }
}
```

- [ ] **Step 4: Run the plan test and watch it pass.** Perf unit tests command.

- [ ] **Step 5: Write the failing origin IT.** `PerfOriginIT` (needs Docker):

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PerfOriginIT {

    @Test
    @Tag("PERF-07")
    void PERF07_theOriginServesSyntheticHostsOverVerifiedTlsAndRecordsEveryRequest() throws Exception {
        Scenario smoke = Scenario.load("smoke");
        List<SyntheticSource> sources = RegistryGenerator.sources(smoke, "o");
        PerfCertificates certs = PerfCertificates.create();
        try (PerfOrigin origin = PerfOrigin.start(certs)) {
            origin.stub(OriginPlan.of(smoke, sources).stubs(OriginPlan.Epoch.PRIME));
            FetcherNetwork network = PerfNetwork.forOrigin(origin.httpsPort(), certs.root());
            OkHttpClient client = new OkHttpClient.Builder().dns(network.dns())
                    .socketFactory(network.socketFactory())
                    .sslSocketFactory(network.sslSocketFactory(), network.trustManager()).build();
            SyntheticSource oscal = sources.stream().filter(s -> s.kind() == SourceKind.OSCAL).findFirst().orElseThrow();

            try (Response response = client.newCall(new Request.Builder()
                    .url("https://" + oscal.host() + OriginPlan.OSCAL_PATH).build()).execute()) {
                assertThat(response.code()).isEqualTo(200);
            }
            assertThat(origin.journal()).singleElement().satisfies(r -> {
                assertThat(r.host()).isEqualTo(oscal.host());
                assertThat(r.status()).isEqualTo(200);
            });
        }
    }
}
```

- [ ] **Step 6: Run and watch it fail.** Perf ITs command: compile errors.

- [ ] **Step 7: Write `PerfCertificates.java`.** One test root CA and one leaf with SAN `*.perf.invalid`, stored as
  PKCS12 at a temp path with a random password (test-only, never logged).

```java
package io.github.mjh5153.comply.perf;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.UUID;
import okhttp3.tls.HeldCertificate;

public final class PerfCertificates {
    private final HeldCertificate root;
    private final Path keystore;
    private final String password;

    private PerfCertificates(HeldCertificate root, Path keystore, String password) {
        this.root = root;
        this.keystore = keystore;
        this.password = password;
    }

    public static PerfCertificates create() {
        try {
            HeldCertificate root = new HeldCertificate.Builder().certificateAuthority(0)
                    .commonName("comply perf root").build();
            HeldCertificate leaf = new HeldCertificate.Builder().commonName("comply perf origin")
                    .addSubjectAlternativeName("*.perf.invalid").signedBy(root).build();
            String password = UUID.randomUUID().toString();
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            store.setKeyEntry("origin", leaf.keyPair().getPrivate(), password.toCharArray(),
                    new Certificate[] {leaf.certificate(), root.certificate()});
            Path keystore = Files.createTempFile("comply-perf-origin-", ".p12");
            try (OutputStream out = Files.newOutputStream(keystore)) {
                store.store(out, password.toCharArray());
            }
            return new PerfCertificates(root, keystore, password);
        } catch (Exception e) {
            throw new IllegalStateException("cannot create perf certificates", e);
        }
    }

    public Path keystore() {
        return keystore;
    }

    public String keystorePassword() {
        return password;
    }

    public X509Certificate root() {
        return root.certificate();
    }

    public Path writeRootPem(Path dir) throws java.io.IOException {
        Path pem = dir.resolve("perf-root.pem");
        Files.writeString(pem, root.certificatePem(), StandardCharsets.US_ASCII);
        return pem;
    }
}
```

- [ ] **Step 8: Write `PerfNetwork.java`.** Same shape as `TlsUpstreams.network()`: every name resolves to
  `203.0.113.10`; every connection goes to `127.0.0.1:<httpsPort>`; only the perf root is trusted.

```java
package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.security.cert.X509Certificate;
import java.util.List;
import javax.net.SocketFactory;
import okhttp3.Dns;
import okhttp3.tls.HandshakeCertificates;

/** The fetcher's network for perf runs: stub DNS, routing to the local origin, the perf CA as the only trust. */
public final class PerfNetwork {
    private PerfNetwork() {
    }

    public static FetcherNetwork forOrigin(int httpsPort, X509Certificate root) {
        HandshakeCertificates trusted = new HandshakeCertificates.Builder().addTrustedCertificate(root).build();
        Dns dns = hostname -> {
            try {
                return List.of(InetAddress.getByAddress(hostname,
                        InetAddress.getByName(TlsUpstreams.TEST_ADDRESS).getAddress()));
            } catch (java.net.UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        };
        SocketFactory routing = new SocketFactory() {
            @Override
            public Socket createSocket() {
                return new Socket() {
                    @Override
                    public void connect(SocketAddress endpoint, int timeout) throws IOException {
                        super.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), httpsPort), timeout);
                    }
                };
            }

            @Override
            public Socket createSocket(String host, int port) {
                throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
            }

            @Override
            public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
                throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
            }

            @Override
            public Socket createSocket(InetAddress host, int port) {
                throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
            }

            @Override
            public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
                throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
            }
        };
        return new FetcherNetwork(dns, routing, trusted.sslSocketFactory(), trusted.trustManager());
    }
}
```

- [ ] **Step 9: Write `PerfOrigin.java`.** A `GenericContainer` of `wiremock/wiremock:3.13.2`, exposing 8080 (admin)
  and 8443 (HTTPS), keystore copied in, gzip off. The journal is read through the admin API
  (`com.github.tomakehurst.wiremock.client.WireMock`).

```java
package io.github.mjh5153.comply.perf;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** The fake origin in its own container, so its CPU is not counted against the crawler. */
public final class PerfOrigin implements AutoCloseable {
    public record OriginRequest(String host, String path, long startedAtMillis, long totalMillis, int status) {
    }

    private final GenericContainer<?> container;
    private final WireMock admin;

    private PerfOrigin(GenericContainer<?> container) {
        this.container = container;
        this.admin = new WireMock(container.getHost(), container.getMappedPort(8080));
    }

    public static PerfOrigin start(PerfCertificates certs) {
        GenericContainer<?> c = new GenericContainer<>(DockerImageName.parse("wiremock/wiremock:3.13.2"))
                .withExposedPorts(8080, 8443)
                .withCopyFileToContainer(MountableFile.forHostPath(certs.keystore()), "/home/wiremock/origin.p12")
                .withCommand("--port", "8080", "--https-port", "8443",
                        "--https-keystore", "/home/wiremock/origin.p12", "--keystore-type", "PKCS12",
                        "--keystore-password", certs.keystorePassword(),
                        "--key-manager-password", certs.keystorePassword(),
                        "--disable-gzip", "--max-request-journal-entries", "200000")
                .waitingFor(Wait.forHttp("/__admin/health").forPort(8080));
        c.start();
        return new PerfOrigin(c);
    }

    public int httpsPort() {
        return container.getMappedPort(8443);
    }

    public void stub(List<MappingBuilder> stubs) {
        admin.resetMappings();
        admin.resetRequests();
        stubs.forEach(admin::register);
    }

    public List<OriginRequest> journal() {
        return admin.getServeEvents().stream().map(PerfOrigin::toRequest).toList();
    }

    private static OriginRequest toRequest(ServeEvent event) {
        LoggedRequest r = event.getRequest();
        String host = r.getHeader("Host").replaceFirst(":\\d+$", "");
        long total = event.getTiming() == null || event.getTiming().getTotalTime() == null
                ? 0 : event.getTiming().getTotalTime();
        int status = event.getResponse() == null ? 0 : event.getResponse().getStatus();
        return new OriginRequest(host, r.getUrl(), r.getLoggedDate().getTime(), total, status);
    }

    @Override
    public void close() {
        container.stop();
    }
}
```

  The request journal is on by default; `--max-request-journal-entries` only raises its size for the 800-source ramp.

- [ ] **Step 10: Run and watch it pass.** Perf ITs command: `PerfOriginIT` and the unit tests pass.

- [ ] **Step 11: Commit.**

```bash
git add platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Fault.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/OriginPlan.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfCertificates.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfNetwork.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfOrigin.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/OriginPlanTest.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfOriginIT.java
git commit -m "Serve synthetic sources from a WireMock origin container over a test CA"
```

---

### Task 4: The crawler child and its isolation rule

**Files:**
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildConfig.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RecordingSleeper.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/MemorySampler.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildResult.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfBeans.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfCrawler.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/MemorySamplerTest.java`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/LiveHostIsolationTest.java`

**Interfaces:**
- Consumes: `PerfNetwork.forOrigin(int, X509Certificate)` (Task 3); `SourceRegistryLoader.fromYaml(Map)`.
- Produces:
  - `record ChildConfig(String dbUrl, String dbUser, String dbPassword, int originPort, Path rootPem, Path registryDir, String gcsEndpoint, String bucket, Duration clockOffset, Path resultFile)`
    with `void write(Path file)` / `static ChildConfig read(Path file)` (Java `Properties`; the file is created with
    owner-only permissions).
  - `record ChildResult(int exitCode, double runSeconds, double fetchP50Ms, double fetchP95Ms, double fetchP99Ms, double normalizeP95Ms, double sleptSeconds, double heapPeakMiB, Double rssPeakMiB, double gcPauseMs, double bytesFetchedMiB, double retries, double rateLimited)`
    with `void write(Path)` / `static ChildResult read(Path)` (Jackson JSON).
  - `PerfCrawler.main(String[] args)`: `args[0]` is the `ChildConfig` file; writes `ChildResult` to `resultFile`;
    exits with the job's exit code.

- [ ] **Step 1: Write the failing sampler test.** `MemorySamplerTest`:

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class MemorySamplerTest {

    @Test
    @Tag("PERF-06")
    void PERF06_peakRssComesFromTheKernelHighWaterMark() {
        String status = "Name:\tjava\nVmPeak:\t 4000000 kB\nVmHWM:\t  524288 kB\nVmRSS:\t  400000 kB\n";
        assertThat(MemorySampler.parseVmHwmMiB(status)).isEqualTo(512.0);
        assertThat(MemorySampler.parseVmHwmMiB("Name:\tjava\n")).isNull();
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theSamplerKeepsTheHighestHeapItSaw() throws Exception {
        try (MemorySampler sampler = MemorySampler.start()) {
            byte[][] garbage = new byte[8][];
            for (int i = 0; i < garbage.length; i++) {
                garbage[i] = new byte[1024 * 1024];
            }
            Thread.sleep(1_200);
            assertThat(sampler.heapPeakMiB()).isPositive();
            assertThat(garbage).hasSize(8);
        }
    }
}
```

- [ ] **Step 2: Run and watch it fail.** Perf unit tests command: compile errors.

- [ ] **Step 3: Write `MemorySampler.java` and `RecordingSleeper.java`.**

```java
package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Samples used heap every second; peak RSS is the kernel's high-water mark (Linux only, null elsewhere). */
public final class MemorySampler implements AutoCloseable {
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "perf-memory-sampler");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong heapPeak = new AtomicLong();

    private MemorySampler() {
    }

    public static MemorySampler start() {
        MemorySampler sampler = new MemorySampler();
        sampler.timer.scheduleAtFixedRate(sampler::sample, 0, 1, TimeUnit.SECONDS);
        return sampler;
    }

    private void sample() {
        long used = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        heapPeak.accumulateAndGet(used, Math::max);
    }

    public double heapPeakMiB() {
        sample();
        return heapPeak.get() / 1048576.0;
    }

    public static double gcPauseMs() {
        long total = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            total += Math.max(0, gc.getCollectionTime());
        }
        return total;
    }

    public static Double rssPeakMiB() {
        try {
            Path status = Path.of("/proc/self/status");
            return Files.exists(status) ? parseVmHwmMiB(Files.readString(status)) : null;
        } catch (IOException e) {
            return null;
        }
    }

    static Double parseVmHwmMiB(String procStatus) {
        for (String line : procStatus.split("\n")) {
            if (line.startsWith("VmHWM:")) {
                return Long.parseLong(line.replaceAll("[^0-9]", "")) / 1024.0;
            }
        }
        return null;
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }
}
```

```java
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
```

- [ ] **Step 4: Run the sampler test and watch it pass.** Perf unit tests command.

- [ ] **Step 5: Write `ChildConfig.java` and `ChildResult.java`.** `ChildConfig.write` stores the ten fields in a
  `java.util.Properties` file created with `PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))`
  when the file system supports POSIX (the file holds a test database password); `read` parses them back
  (`Duration.parse` for `clockOffset`, `Path.of` for paths, `Integer.parseInt` for the port). `ChildResult` is a plain
  record serialized with a shared `new ObjectMapper()`; `rssPeakMiB` may be `null`.

- [ ] **Step 6: Write `PerfBeans.java`.** Deliberately not `@Configuration` (same rule as `IngestionTestBeans`).

```java
package io.github.mjh5153.comply.perf;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.adapters.store.GcsRawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Extra configuration for the perf child (PERF-07): the network, registry, raw store, clock offset, sleeper and
 * meter registry are swapped; everything else is the production object graph. Not @Configuration: only PerfCrawler,
 * which passes this class explicitly, gets these beans. LiveHostIsolationTest enforces that.
 */
final class PerfBeans {
    private static volatile ChildConfig config;
    static final RecordingSleeper SLEEPER = new RecordingSleeper(Sleeper.system());

    static void use(ChildConfig current) {
        config = current;
    }

    private static ChildConfig config() {
        return Objects.requireNonNull(config, "call PerfBeans.use(config) before starting the job");
    }

    @Bean
    @Primary
    FetcherNetwork perfFetcherNetwork() throws Exception {
        try (var in = Files.newInputStream(config().rootPem())) {
            X509Certificate root = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
            return PerfNetwork.forOrigin(config().originPort(), root);
        }
    }

    @Bean
    @Primary
    SourceRegistry perfSourceRegistry() throws IOException {
        Map<String, String> files = new TreeMap<>();
        try (Stream<Path> list = Files.list(config().registryDir())) {
            for (Path p : list.filter(p -> p.toString().endsWith(".yaml")).toList()) {
                files.put(p.getFileName().toString(), Files.readString(p, StandardCharsets.UTF_8));
            }
        }
        return SourceRegistryLoader.fromYaml(files);
    }

    @Bean
    @Primary
    RawArtifactStore perfRawArtifactStore() {
        Storage storage = StorageOptions.newBuilder().setHost(config().gcsEndpoint()).setProjectId("comply-perf")
                .setCredentials(NoCredentials.getInstance()).build().getService();
        return new GcsRawArtifactStore(storage, config().bucket());
    }

    /** A real, ticking clock; only shifted for the priming run (spec D6, plan D7). */
    @Bean
    @Primary
    Clock perfClock() {
        return Clock.offset(SystemClock.utc(), config().clockOffset());
    }

    @Bean
    @Primary
    Sleeper perfSleeper() {
        return SLEEPER;
    }

    /** One registry for the run: per-source tags dropped so percentiles cover every fetch. */
    @Bean
    @Primary
    MeterRegistry perfMeters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(MeterFilter.ignoreTags("source_id")).meterFilter(new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig base) {
                if (id.getName().equals("comply.fetch.duration") || id.getName().equals("comply.normalization.duration")) {
                    return DistributionStatisticConfig.builder().percentiles(0.5, 0.95, 0.99).build().merge(base);
                }
                return base;
            }
        });
        return registry;
    }
}
```

- [ ] **Step 7: Write `PerfCrawler.java`.**

```java
package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.runtime.ingestion.ComplyIngestionApplication;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** The crawler child: the production job plus PerfBeans, one run, then measurements to a JSON file. */
public final class PerfCrawler {
    private PerfCrawler() {
    }

    public static void main(String[] args) throws Exception {
        ChildConfig config = ChildConfig.read(Path.of(args[0]));
        PerfBeans.use(config);
        try (MemorySampler sampler = MemorySampler.start()) {
            long started = System.nanoTime();
            ConfigurableApplicationContext context = new SpringApplicationBuilder(
                    ComplyIngestionApplication.class, PerfBeans.class)
                    .properties("COMPLY_DB_URL=" + config.dbUrl(), "COMPLY_DB_USER=" + config.dbUser(),
                            "COMPLY_DB_PASSWORD=" + config.dbPassword())
                    .run();
            double runSeconds = (System.nanoTime() - started) / 1e9;
            MeterRegistry meters = context.getBean(MeterRegistry.class);
            Timer fetch = meters.find("comply.fetch.duration").timer();
            Timer normalize = meters.find("comply.normalization.duration").timer();
            ChildResult result = new ChildResult(0, runSeconds,
                    percentileMs(fetch, 0.5), percentileMs(fetch, 0.95), percentileMs(fetch, 0.99),
                    percentileMs(normalize, 0.95), PerfBeans.SLEEPER.seconds(), sampler.heapPeakMiB(),
                    MemorySampler.rssPeakMiB(), MemorySampler.gcPauseMs(),
                    count(meters, "comply.fetch.bytes") / 1048576.0, count(meters, "comply.fetch.retries"),
                    count(meters, "comply.fetch.rate.limited"));
            int exit = SpringApplication.exit(context);
            result.withExitCode(exit).write(config.resultFile());
            System.exit(exit);
        }
    }

    static double percentileMs(Timer timer, double p) {
        if (timer == null) {
            return 0;
        }
        for (ValueAtPercentile v : timer.takeSnapshot().percentileValues()) {
            if (Math.abs(v.percentile() - p) < 1e-9) {
                return v.value(TimeUnit.MILLISECONDS);
            }
        }
        return 0;
    }

    static double count(MeterRegistry meters, String name) {
        return meters.find(name).counters().stream().mapToDouble(c -> c.count()).sum();
    }
}
```

  Add `ChildResult withExitCode(int exitCode)` (returns a copy) to `ChildResult`.

- [ ] **Step 8: Extend `LiveHostIsolationTest`.** The perf child starts the job with `PerfBeans`, not
  `IngestionTestBeans`. Allow exactly that, and only in `comply-crawler-perf`:
  - in the `JOB_CLASS` loop, accept the start when `argumentsContainTestBeans(...)` is true **or** when
    `name.startsWith("comply-crawler-perf/")` and the argument list contains `PerfBeans.class`;
  - after the loop, when any perf file started the job, assert that
    `comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfBeans.java` contains `@Primary`,
    `PerfNetwork.forOrigin(` and does not contain `@Configuration`; add a violation otherwise;
  - add `PerfNetwork\\.forOrigin\\(` to `STUB_USED` (so any future fetcher built in the perf module counts as stubbed
    only through it).
  - Update the class Javadoc: "…every job test passes IngestionTestBeans, or, in comply-crawler-perf, PerfBeans
    (PERF-07)." Add `@Tag("PERF-07")` to the test method and rename it
    `TEST16_PRE06_PERF07_noTestCanReachALiveAuthority`; add `"PERF-07"` to the class `@Implements`.

- [ ] **Step 9: Run.** Perf unit tests command and traceability unit tests command: all pass.

- [ ] **Step 10: Commit.**

```bash
git add platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildConfig.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildResult.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RecordingSleeper.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/MemorySampler.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/MemorySamplerTest.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfBeans.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfCrawler.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/LiveHostIsolationTest.java
git commit -m "Run the production ingestion job as a measured perf child with only test seams swapped"
```

---

### Task 5: Politeness auditor, target checks and the Bencher report

**Files:**
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PolitenessAuditor.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RunResult.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/TargetCheck.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/BencherReport.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PolitenessAuditorTest.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/TargetCheckTest.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/BencherReportTest.java`

**Interfaces:**
- Consumes: `PerfOrigin.OriginRequest` (Task 3), `ChildResult` (Task 4), `Scenario`, `Fault`.
- Produces:
  - `PolitenessAuditor.violations(List<OriginRequest> journal, Map<String, Long> minIntervalMillisByHost) → List<String>`
    (tolerance 50 ms; a violation is a gap shorter than the minimum or an overlap with the previous request's end).
  - `record RunResult(String scenario, int sources, String mode, ChildResult child, boolean oom, boolean timedOut, int politenessViolations, double originServeP95Ms, double unchangedRatioPct, Map<String, Integer> failuresByClass, List<String> breaches)`.
  - `TargetCheck.breaches(Scenario s, RunResult partial, Map<String, String> outcomeBySourceId, Map<String, Fault> faultBySourceId) → List<String>`.
  - `BencherReport.write(List<RunResult> results, Path file)` (BMF v1, one benchmark per scenario, parameters
    `sources` and `mode`).

- [ ] **Step 1: Write the failing tests.**

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PolitenessAuditorTest {
    static final Map<String, Long> TEN_SECONDS = Map.of("a.perf.invalid", 10_000L, "b.perf.invalid", 10_000L);

    @Test
    @Tag("PERF-03")
    void PERF03_aCleanJournalHasNoViolations() {
        List<OriginRequest> journal = List.of(
                new OriginRequest("a.perf.invalid", "/x", 0, 100, 200),
                new OriginRequest("b.perf.invalid", "/x", 50, 100, 200),
                new OriginRequest("a.perf.invalid", "/y", 10_000, 100, 200));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).isEmpty();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aShortGapAndAnOverlapAreBothCaught() {
        List<OriginRequest> journal = List.of(
                new OriginRequest("a.perf.invalid", "/x", 0, 12_000, 200),
                new OriginRequest("a.perf.invalid", "/y", 11_000, 10, 200),
                new OriginRequest("b.perf.invalid", "/x", 0, 10, 200),
                new OriginRequest("b.perf.invalid", "/y", 3_000, 10, 200));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).hasSize(2)
                .anyMatch(v -> v.contains("a.perf.invalid") && v.contains("overlap"))
                .anyMatch(v -> v.contains("b.perf.invalid") && v.contains("gap"));
    }
}
```

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TargetCheckTest {
    static final Scenario ONE_X = new Scenario("load-warm-1x", 50, 0.4, 2, 6, 0.05, false, null, null, null,
            List.of(), 900, new Scenario.Targets(600, 768), true);

    static RunResult result(double seconds, Double rss, boolean oom, boolean timedOut) {
        ChildResult child = new ChildResult(0, seconds, 1, 2, 3, 4, 5, 100, rss, 6, 7, 0, 0);
        return new RunResult("load-warm-1x", 50, "container", child, oom, timedOut, 0, 0, 95, Map.of(), List.of());
    }

    @Test
    @Tag("PERF-06")
    void PERF06_runTimeRssOomAndTimeoutAreEachABreach() {
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false), Map.of(), Map.of())).isEmpty();
        assertThat(TargetCheck.breaches(ONE_X, result(601, 700.0, false, false), Map.of(), Map.of()))
                .containsExactly("run-duration 601 s > 600 s");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 800.0, false, false), Map.of(), Map.of()))
                .containsExactly("rss-peak 800 MiB > 768 MiB");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, true, false), Map.of(), Map.of()))
                .contains("out of memory");
        assertThat(TargetCheck.breaches(ONE_X, result(900, null, false, true), Map.of(), Map.of()))
                .contains("timed out at the 900 s cap");
    }

    @Test
    @Tag("PERF-04")
    void PERF04_faultedSourcesMustFailWithTheirClassAndHealthySourcesMustNot() {
        Map<String, Fault> faults = Map.of("slow", Fault.SLOW, "limited", Fault.RATE_LIMITED,
                "redirect", Fault.OFF_ALLOW_REDIRECT, "huge", Fault.OVERSIZE, "fine", Fault.NONE);
        Map<String, String> good = Map.of("slow", "UNCHANGED", "limited", "FAILED:TRANSIENT",
                "redirect", "FAILED:POLICY_REJECTED", "huge", "FAILED:LIMIT_EXCEEDED", "fine", "CHANGED_STORED");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false), good, faults)).isEmpty();

        Map<String, String> bad = new java.util.HashMap<>(good);
        bad.put("fine", "FAILED:TRANSIENT");
        bad.put("redirect", "UNCHANGED");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false), bad, faults))
                .containsExactlyInAnyOrder("fine: expected success, got FAILED:TRANSIENT",
                        "redirect: expected FAILED:POLICY_REJECTED, got UNCHANGED");
    }
}
```

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BencherReportTest {

    @Test
    @Tag("PERF-05")
    void PERF05_theReportIsBencherMetricFormatWithEveryMeasure(@TempDir Path dir) throws Exception {
        ChildResult child = new ChildResult(0, 420, 110, 250, 900, 80, 300, 350, 610.0, 1200, 12.5, 1, 0);
        RunResult run = new RunResult("load-warm-1x", 50, "container", child, false, false, 0, 40, 94,
                Map.of("TRANSIENT", 2), List.of());
        Path file = dir.resolve("results.json");

        BencherReport.write(List.of(run), file);

        JsonNode entry = new ObjectMapper().readTree(Files.readString(file)).get("load-warm-1x").get(0);
        assertThat(entry.get("parameters").get("sources").asInt()).isEqualTo(50);
        JsonNode m = entry.get("measures");
        assertThat(m.get("run-duration").get("value").asDouble()).isEqualTo(420);
        assertThat(m.get("fetch-latency").get("p95").asDouble()).isEqualTo(250);
        assertThat(m.get("politeness-violations").get("value").asDouble()).isZero();
        assertThat(m.get("target-breaches").get("value").asDouble()).isZero();
        assertThat(m.get("rss-peak").get("value").asDouble()).isEqualTo(610);
        assertThat(m.get("failures").get("transient").asDouble()).isEqualTo(2);
        assertThat(m.fieldNames()).toIterable().contains("sources-per-minute", "origin-serve-time",
                "politeness-wait", "heap-peak", "gc-pause", "bytes-fetched", "unchanged-ratio", "retries",
                "rate-limited", "normalize-latency", "exit-status", "oom");
    }
}
```

- [ ] **Step 2: Run and watch them fail.** Perf unit tests command: compile errors.

- [ ] **Step 3: Write `PolitenessAuditor.java`.**

```java
package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Per host: request starts at least 60 s / maxRequestsPerMinute apart, and never two requests at once (PERF-03). */
public final class PolitenessAuditor {
    static final long TOLERANCE_MILLIS = 50;

    private PolitenessAuditor() {
    }

    public static List<String> violations(List<OriginRequest> journal, Map<String, Long> minIntervalMillisByHost) {
        List<String> out = new ArrayList<>();
        Map<String, List<OriginRequest>> byHost = journal.stream()
                .collect(Collectors.groupingBy(OriginRequest::host));
        for (Map.Entry<String, List<OriginRequest>> host : byHost.entrySet()) {
            Long min = minIntervalMillisByHost.get(host.getKey());
            if (min == null) {
                out.add(host.getKey() + ": request to a host outside the generated registry");
                continue;
            }
            List<OriginRequest> sorted = host.getValue().stream()
                    .sorted(Comparator.comparingLong(OriginRequest::startedAtMillis)).toList();
            for (int i = 1; i < sorted.size(); i++) {
                OriginRequest prev = sorted.get(i - 1);
                OriginRequest next = sorted.get(i);
                long gap = next.startedAtMillis() - prev.startedAtMillis();
                if (next.startedAtMillis() + TOLERANCE_MILLIS < prev.startedAtMillis() + prev.totalMillis()) {
                    out.add(host.getKey() + ": overlap at " + next.path());
                } else if (gap + TOLERANCE_MILLIS < min) {
                    out.add(host.getKey() + ": gap " + gap + " ms < " + min + " ms before " + next.path());
                }
            }
        }
        return out;
    }
}
```

- [ ] **Step 4: Write `RunResult.java` and `TargetCheck.java`.** `RunResult` is the record from the interface list
  with `RunResult withBreaches(List<String> breaches)`. `TargetCheck.breaches`:
  - `timedOut` → `"timed out at the <cap> s cap"`; `oom` → `"out of memory"`;
  - `targets.runSeconds` set and `child.runSeconds > runSeconds` → `"run-duration <round(runSeconds)> s > <target> s"`;
  - `targets.rssMiB` set and `child.rssPeakMiB != null` and above → `"rss-peak <round> MiB > <target> MiB"`;
  - `child.exitCode != 0` → `"exit status <n>"`;
  - per source with a fault: expected outcome `FAILED:TRANSIENT` for RATE_LIMITED, SERVER_ERROR and HANG;
    `FAILED:POLICY_REJECTED` for OFF_ALLOW_REDIRECT; `FAILED:LIMIT_EXCEEDED` for OVERSIZE; any outcome not starting
    with `FAILED` for NONE, SLOW and BIG. Message formats exactly as in `TargetCheckTest`
    (`"<id>: expected success, got <o>"`, `"<id>: expected <e>, got <o>"`). The outcome map values come from
    Task 6's query: `outcome` alone, or `FAILED:<failure_class>`. Before coding the expected classes, read the
    failure-class table in `docs/runbooks/ingestion.md`; if it contradicts this list, stop and report it.

- [ ] **Step 5: Write `BencherReport.java`.** BMF v1: `{ "<scenario>": [ { "parameters": {"sources": n, "mode": m},
  "measures": { ... } } ] }`, entries of the same scenario appended to one array. Measures (metric `value` unless
  stated): `run-duration` (s), `sources-per-minute`, `fetch-latency` (`p50`, `p95`, `p99`, ms), `origin-serve-time`
  (`p95`, ms), `politeness-wait` (s), `politeness-violations`, `heap-peak` (MiB), `rss-peak` (MiB, omitted when null),
  `gc-pause` (ms), `bytes-fetched` (MiB), `unchanged-ratio` (%), `failures` (one metric per class in lower case plus
  `total`), `retries`, `rate-limited`, `normalize-latency` (`p95`, ms), `exit-status`, `oom` (0/1),
  `target-breaches` (count of `breaches`). Use `ObjectMapper` with `ObjectNode`; write with
  `writerWithDefaultPrettyPrinter()`.

- [ ] **Step 6: Run and watch them pass.** Perf unit tests command.

- [ ] **Step 7: Commit.**

```bash
git add platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PolitenessAuditor.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PolitenessAuditorTest.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RunResult.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/TargetCheck.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/TargetCheckTest.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/BencherReport.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/BencherReportTest.java
git commit -m "Audit politeness, check scenario targets and write Bencher Metric Format results"
```

---

### Task 6: Orchestrator, process mode and the smoke run

**Files:**
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildLauncher.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Orchestrator.java`
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfMain.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/CrawlerPerfSmokeIT.java`

**Interfaces:**
- Consumes: everything from Tasks 2–5; `PostgresTestDatabase.get()`, `.loginAs("ingestion_rw")`, `.admin()`.
- Produces:
  - `enum Mode { PROCESS, CONTAINER }`; `interface ChildLauncher { Launch run(Path configFile, Duration cap) }`,
    `record Launch(int exitCode, boolean oom, boolean timedOut)`; `ChildLauncher.process(Path workDir)`.
  - `Orchestrator implements AutoCloseable`: `static Orchestrator start(Path workDir, ChildLauncher launcher, String mode)`;
    `RunResult run(Scenario s)` (one size, priming included for warm scenarios).
  - `PerfMain.main`: `--scenario <name>[,<name>…] | --weekly`, `--mode process|container`, `--sources <n>`,
    `--out <file>`; exit 0 all targets met, 1 any breach, 2 harness error.

- [ ] **Step 1: Write the failing smoke IT.**

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrawlerPerfSmokeIT {

    @Test
    @Tag("PERF-03")
    @Tag("PERF-07")
    void PERF03_PERF07_smokeRunCrawlsOnlySyntheticHostsPolitelyAndMeasuresTheRun(@TempDir Path work)
            throws Exception {
        try (Orchestrator orchestrator = Orchestrator.start(work, ChildLauncher.process(work), "process")) {
            RunResult result = orchestrator.run(Scenario.load("smoke"));

            assertThat(result.child().exitCode()).isZero();
            assertThat(result.politenessViolations()).isZero();
            assertThat(result.breaches()).isEmpty();
            assertThat(result.child().fetchP95Ms()).as("the meter registry recorded fetches").isPositive();
            assertThat(result.child().sleptSeconds()).as("real politeness waits happened").isPositive();
            assertThat(result.unchangedRatioPct()).isBetween(1.0, 99.0);
            assertThat(orchestrator.lastJournal()).isNotEmpty()
                    .allSatisfy(r -> assertThat(r.host()).endsWith(".perf.invalid"));
        }
    }
}
```

  Add `List<OriginRequest> lastJournal()` to `Orchestrator`'s interface.

- [ ] **Step 2: Run and watch it fail.** Perf ITs command: compile errors.

- [ ] **Step 3: Write `ChildLauncher.java` (process mode).** Builds `java` from `ProcessHandle.current().info().command()`,
  arguments: `-Djdk.net.hosts.file=<platform>/test-hosts.txt`, `-XX:MaxRAMPercentage=75`, `-cp <classpath>`,
  `io.github.mjh5153.comply.perf.PerfCrawler`, `<configFile>`. The classpath is
  `<module>/target/test-classes` + `:` + the contents of `<module>/target/perf-classpath.txt`; resolve `<module>`
  as the directory holding `target/perf-classpath.txt`, found by walking up from
  `Path.of("").toAbsolutePath()` and checking `comply-crawler-perf/` beneath `platform/` (fail with a clear message
  if missing: "run mvn -pl comply-crawler-perf test-compile first"). Redirect stdout and stderr to
  `<workDir>/child-<n>.log`. Wait `cap`; on timeout `destroyForcibly()` and return `timedOut=true`. Exit code 137 or
  an `OutOfMemoryError` line in the log → `oom=true`. Pass `-XX:+ExitOnOutOfMemoryError` too, so an OOM ends the
  child.

- [ ] **Step 4: Write `Orchestrator.java`.** `start`: `PostgresTestDatabase.get()`; a fake GCS `GenericContainer`
  (`fsouza/fake-gcs-server:1.56.1`, port 4443, command `-scheme http -port 4443`) and bucket `comply-perf-raw`
  created through a `Storage` client as in `GcsRawArtifactStoreIT`; `PerfCertificates.create()`;
  `PerfOrigin.start(certs)`; the root PEM written into `workDir`. `run(s)`:
  1. `runTag` = 6 lower-case hex chars from a fresh `UUID`; `sources = RegistryGenerator.sources(s, runTag)`;
     `plan = OriginPlan.of(s, sources)`.
  2. If `!s.cold()`: write the registry with `RegistryGenerator.files(sources, 60)` to `workDir/registry-<tag>-prime`,
     `origin.stub(plan.stubs(PRIME))`, launch with `clockOffset = Duration.ofDays(-1)` and cap
     `Duration.ofSeconds(s.capSeconds())`; a non-zero exit is a harness error (`IllegalStateException`, "priming
     run failed").
  3. Write the timed registry with `RegistryGenerator.files(sources, s.maxRequestsPerMinute())` to
     `workDir/registry-<tag>-timed`, `origin.stub(plan.stubs(TIMED))` (this also clears the journal), launch with
     `clockOffset = Duration.ZERO`.
  4. Read `ChildResult` (or, if the child died, a zeroed result with `exitCode` from the launch); keep
     `lastJournal = origin.journal()`; `politenessViolations = PolitenessAuditor.violations(lastJournal,
     plan.minIntervalMillisByHost(s.maxRequestsPerMinute())).size()`; `originServeP95Ms` from the journal's
     `totalMillis` (nearest-rank p95).
  5. Query, as superuser through `PostgresTestDatabase.get().admin()`:
     `select source_id, request_key, outcome, failure_class from comply.source_check where source_id like 'perf-<tag>-%' and scheduled_date = ?`
     with today's UTC date. `unchangedRatioPct` = rows with `outcome = 'UNCHANGED'` × 100 / rows;
     `failuresByClass` = counts of `failure_class` where `outcome = 'FAILED'`; outcome per source = the worst of its
     rows (`FAILED:<class>` if any row failed, else `CHANGED_STORED` if any changed, else `UNCHANGED`).
  6. `breaches = TargetCheck.breaches(...)` plus one `"politeness: <first violation>"` entry when violations exist.
  Each `ChildConfig` uses a fresh `loginAs("ingestion_rw")` login.

- [ ] **Step 5: Write `PerfMain.java`.** Parses the flags; `--weekly` = `load-warm-1x, load-warm-2x, load-warm-10x,
  load-cold-1x, fault-mix, big-artifact` (Task 7 adds the files). For a scenario with a non-empty `ramp`, calls
  `Ramp.run` (Task 7). Writes `BencherReport` to `--out` with only the results whose scenario has `report: true`
  (smoke never reaches Bencher), prints one summary line per result, and when
  `GITHUB_STEP_SUMMARY` is set appends a Markdown table (scenario, sources, run seconds, RSS, violations, breaches).
  Catches every exception → message to stderr, exit 2.

- [ ] **Step 6: Run and watch the smoke IT pass.** Perf ITs command. Expected: `CrawlerPerfSmokeIT` passes in about
  2–3 minutes (two Spring starts plus waits at 1 s per host).

- [ ] **Step 7: Run the traceability unit tests.** Traceability unit tests command: green (the new test names
  and tags follow rules 4 and 5). `TraceabilityIT` is proven by CI (D12).

- [ ] **Step 8: Commit.**

```bash
git add platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildLauncher.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Orchestrator.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfMain.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/CrawlerPerfSmokeIT.java
git commit -m "Orchestrate perf runs in process mode and smoke-test the harness on every build"
```

---

### Task 7: Container mode, the stress ramp and the scenario files

**Files:**
- Modify: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildLauncher.java` (add `container(...)`)
- Create: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Ramp.java`
- Create: `platform/comply-crawler-perf/src/test/resources/scenarios/load-warm-1x.yaml`, `load-warm-2x.yaml`,
  `load-warm-10x.yaml`, `load-cold-1x.yaml`, `stress-ramp.yaml`, `fault-mix.yaml`, `big-artifact.yaml`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RampTest.java`
- Test: `platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ScenarioFilesTest.java`

**Interfaces:**
- Consumes: `Orchestrator.run(Scenario)` (Task 6).
- Produces: `ChildLauncher.container(Path workDir, Path platformDir, Path m2Repository)`;
  `Ramp.run(Scenario s, Function<Scenario, RunResult> runner) → List<RunResult>` (stops after the first result with
  breaches; that result's breach is "the first limit broken").

- [ ] **Step 1: Write the failing tests.**

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class RampTest {

    @Test
    @Tag("PERF-06")
    void PERF06_theRampStopsAtTheFirstBrokenLimitAndReportsIt() {
        Scenario ramp = Scenario.load("stress-ramp");
        List<Integer> asked = new ArrayList<>();
        List<RunResult> results = Ramp.run(ramp, s -> {
            asked.add(s.sources());
            List<String> breaches = s.sources() >= 200 ? List.of("timed out at the 2700 s cap") : List.of();
            ChildResult child = new ChildResult(0, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 0, 0);
            return new RunResult("stress-ramp", s.sources(), "container", child, false, !breaches.isEmpty(), 0, 0, 0,
                    Map.of(), breaches);
        });
        assertThat(asked).containsExactly(50, 100, 200);
        assertThat(results).last().satisfies(r -> assertThat(r.breaches()).containsExactly("timed out at the 2700 s cap"));
    }
}
```

```java
package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ScenarioFilesTest {

    @Test
    @Tag("PERF-04")
    void PERF04_everyScenarioFileLoadsWithTheSpecValues() {
        for (String name : List.of("smoke", "load-warm-1x", "load-warm-2x", "load-warm-10x", "load-cold-1x",
                "stress-ramp", "fault-mix", "big-artifact")) {
            assertThat(Scenario.load(name).name()).isEqualTo(name);
        }
        assertThat(Scenario.load("load-warm-1x").targets()).isEqualTo(new Scenario.Targets(600, 768));
        assertThat(Scenario.load("load-cold-1x").cold()).isTrue();
        assertThat(Scenario.load("stress-ramp").ramp()).containsExactly(50, 100, 200, 400, 800);
        assertThat(Scenario.load("fault-mix").faults())
                .isEqualTo(new Scenario.Faults(0.10, 0.05, 0.05, 0.02, 1));
        assertThat(Scenario.load("big-artifact").bigArtifactMiB()).isEqualTo(45);
        assertThat(Scenario.load("big-artifact").oversizeArtifactMiB()).isEqualTo(60);
        assertThat(Scenario.load("load-warm-10x").sources()).isEqualTo(500);
        assertThat(Scenario.load("load-warm-10x").targets()).isEqualTo(Scenario.Targets.NONE);
    }
}
```

- [ ] **Step 2: Run and watch them fail.** Perf unit tests command.

- [ ] **Step 3: Write the scenario files.** Each starts with a one-line `#` comment saying what it measures.

| File | name | sources | cold | maxRequestsPerMinute | capSeconds | targets | other |
|------|------|---------|------|----------------------|------------|---------|-------|
| load-warm-1x.yaml | load-warm-1x | 50 | false | 6 | 900 | runSeconds 600, rssMiB 768 | |
| load-warm-2x.yaml | load-warm-2x | 100 | false | 6 | 2700 | none | |
| load-warm-10x.yaml | load-warm-10x | 500 | false | 6 | 2700 | none | |
| load-cold-1x.yaml | load-cold-1x | 50 | true | 6 | 900 | runSeconds 600, rssMiB 768 | |
| stress-ramp.yaml | stress-ramp | 50 | true | 6 | 2700 | rssMiB 768 | ramp [50, 100, 200, 400, 800] |
| fault-mix.yaml | fault-mix | 50 | false | 6 | 2700 | none | faults 0.10/0.05/0.05/0.02/1 |
| big-artifact.yaml | big-artifact | 2 | true | 6 | 900 | rssMiB 768 | ecfrShare 0.0, sourcesPerHost 1, bigArtifactMiB 45, oversizeArtifactMiB 60 |

  All: `ecfrShare: 0.4` (except big-artifact), `sourcesPerHost: 2` (except big-artifact), `changedShare: 0.05`,
  `report: true`. The 1800 s Cloud Run job limit is not a separate rule: a ramp step over 1800 s still shows its
  real `run-duration` in the report, and the 2700 s cap stops it as `timedOut`.

- [ ] **Step 4: Write `Ramp.java`.** For each size in `s.ramp()`, `runner.apply(s.withSources(size))`; append; stop
  after the first result whose `breaches()` is non-empty.

- [ ] **Step 5: Add container mode to `ChildLauncher`.** A `GenericContainer` of
  `eclipse-temurin:17-jre@sha256:7b3f930567d8ba7b2abb76dda6a57a4ee8d626e561358e59913dd10a86284acf`:
  - `withNetworkMode("host")`;
  - `withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withNanoCPUs(1_000_000_000L).withMemory(1_073_741_824L).withMemorySwap(1_073_741_824L))`;
  - read-only binds at identical paths for `m2Repository` and `platformDir`; read-write bind for `workDir`;
  - command `java -Djdk.net.hosts.file=<platformDir>/test-hosts.txt -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -cp <classpath> io.github.mjh5153.comply.perf.PerfCrawler <configFile>`;
  - `withStartupCheckStrategy(new IsRunningStartupCheckStrategy())`; after `start()`, wait with
    `DockerClientFactory.instance().client().waitContainerCmd(id).exec(new WaitContainerResultCallback()).awaitStatusCode(cap.toSeconds(), TimeUnit.SECONDS)`;
    on timeout stop the container and return `timedOut=true`; otherwise read `inspectContainerCmd(id).exec().getState().getOOMKilled()`
    and the exit code; copy `container.getLogs()` to `workDir/child-<n>.log`; stop the container.
  - `PerfMain --mode container` uses it with `platformDir` = the repo's `platform` directory and `m2Repository` =
    `~/.m2/repository`.

- [ ] **Step 6: Run and watch the unit tests pass.** Perf unit tests command.

- [ ] **Step 7: Run one scenario locally in process mode.** Build first:
  `./platform/mvnw -B -f platform/pom.xml -pl comply-crawler-perf -am test-compile`, then
  `java -Dapi.version=1.44 -Djdk.net.hosts.file=platform/test-hosts.txt -cp "platform/comply-crawler-perf/target/test-classes:$(cat platform/comply-crawler-perf/target/perf-classpath.txt)" io.github.mjh5153.comply.perf.PerfMain --scenario big-artifact --mode process --out /private/tmp/claude-501/s/751350930466/scratchpad/big-artifact.json`.
  Expected: exit 0, the 60 MiB source `FAILED:LIMIT_EXCEEDED`, the 45 MiB source stored. Container mode is not run
  locally (D10).

- [ ] **Step 8: Commit.**

```bash
git add platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ChildLauncher.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Ramp.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/RampTest.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/ScenarioFilesTest.java platform/comply-crawler-perf/src/test/resources/scenarios/load-warm-1x.yaml platform/comply-crawler-perf/src/test/resources/scenarios/load-warm-2x.yaml platform/comply-crawler-perf/src/test/resources/scenarios/load-warm-10x.yaml platform/comply-crawler-perf/src/test/resources/scenarios/load-cold-1x.yaml platform/comply-crawler-perf/src/test/resources/scenarios/stress-ramp.yaml platform/comply-crawler-perf/src/test/resources/scenarios/fault-mix.yaml platform/comply-crawler-perf/src/test/resources/scenarios/big-artifact.yaml
git commit -m "Add the capped container mode, the stress ramp and the weekly scenario files"
```

---

### Task 8: The workflow, Bencher gates, requirement status and runbook

**Files:**
- Create: `.github/workflows/crawler-perf.yml`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (PERF rows → `IMPLEMENTED`)
- Create: `docs/runbooks/crawler-performance.md`

**Interfaces:**
- Consumes: `PerfMain` flags and exit codes (Task 6).

- [ ] **Step 1: Write the failing workflow test.** Add to `CiWorkflowTest`:

```java
    static final String PERF = ".github/workflows/crawler-perf.yml";

    @Test
    @Tag("PERF-01")
    @Tag("PERF-02")
    @Tag("PERF-05")
    @Tag("PERF-07")
    void PERF01_PERF02_PERF05_PERF07_perfWorkflowGatesOnTargetsPolitenessAndFetchTrendWithoutCloudAccess()
            throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(PERF));

        assertThat(workflow).contains("cron: '0 6 * * 0'", "workflow_dispatch:", "timeout-minutes: 300",
                "--mode container", "uses: bencherdev/bencher@v0.6.20",
                "--project comply-crawler", "--testbed gha-ubuntu-1cpu-1g", "--adapter json", "--error-on-alert",
                "--threshold-measure target-breaches --threshold-metric value --threshold-test static --threshold-upper-boundary 0",
                "--threshold-measure politeness-violations --threshold-metric value --threshold-test static --threshold-upper-boundary 0",
                "--threshold-measure fetch-latency --threshold-metric p95 --threshold-test percentage --threshold-max-sample-size 1 --threshold-upper-boundary 0.20",
                "--thresholds-reset", "BENCHER_API_KEY: ${{ secrets.BENCHER_API_KEY }}",
                "TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/", "retention-days: 90");
        // No cloud access (PERF-07): no workload identity, no OIDC token, no gcloud.
        assertThat(workflow).doesNotContain("id-token", "google-github-actions", "gcloud", "COMPLY_WIF_PROVIDER");
        // The key is never exposed to pull requests.
        assertThat(workflow).doesNotContain("pull_request");
    }
```

- [ ] **Step 2: Run and watch it fail.**
  `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='CiWorkflowTest' -Dsurefire.failIfNoSpecifiedTests=false`:
  `NoSuchFileException`.

- [ ] **Step 3: Write `.github/workflows/crawler-perf.yml`.**

```yaml
# implements: PERF-01, PERF-02, PERF-05, PERF-07
# Crawler performance, load and stress runs against a fake origin (spec 2026-12-17). No cloud access.
name: crawler-perf

on:
  schedule:
    - cron: '0 6 * * 0'
  workflow_dispatch:
    inputs:
      scenario:
        description: 'Scenario name(s), comma-separated, or "weekly"'
        required: true
        default: weekly
      sources:
        description: 'Optional source count override'
        required: false
        default: ''

permissions:
  contents: read

concurrency:
  group: crawler-perf
  cancel-in-progress: false

jobs:
  perf:
    runs-on: ubuntu-latest
    timeout-minutes: 300
    env:
      TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/
    steps:
      - uses: actions/checkout@v4
      - name: Set up Java 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
          cache: maven
      - name: Build the harness
        run: ./platform/mvnw -B -f platform/pom.xml -pl comply-crawler-perf -am test-compile -DskipTests
      - name: Run scenarios
        id: perf
        continue-on-error: true
        env:
          SCENARIO: ${{ github.event.inputs.scenario || 'weekly' }}
          SOURCES: ${{ github.event.inputs.sources }}
        run: |
          set -euo pipefail
          args=(--mode container --out results.json)
          if [ "$SCENARIO" = "weekly" ]; then args+=(--weekly); else args+=(--scenario "$SCENARIO"); fi
          if [ -n "$SOURCES" ]; then args+=(--sources "$SOURCES"); fi
          java -Dapi.version=1.44 -Djdk.net.hosts.file=platform/test-hosts.txt \
            -cp "platform/comply-crawler-perf/target/test-classes:$(cat platform/comply-crawler-perf/target/perf-classpath.txt)" \
            io.github.mjh5153.comply.perf.PerfMain "${args[@]}"
      - name: Keep raw results
        if: always() && hashFiles('results.json') != ''
        uses: actions/upload-artifact@v4
        with:
          name: crawler-perf-results
          path: results.json
          retention-days: 90
      - name: Install Bencher CLI
        if: always() && hashFiles('results.json') != ''
        uses: bencherdev/bencher@v0.6.20
      - name: Upload to Bencher
        if: always() && hashFiles('results.json') != ''
        env:
          BENCHER_API_KEY: ${{ secrets.BENCHER_API_KEY }}
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
        run: |
          bencher run --project comply-crawler --branch "$GITHUB_REF_NAME" --hash "$GITHUB_SHA" \
            --testbed gha-ubuntu-1cpu-1g --adapter json --file results.json --error-on-alert \
            --threshold-measure target-breaches --threshold-metric value --threshold-test static --threshold-upper-boundary 0 \
            --threshold-measure politeness-violations --threshold-metric value --threshold-test static --threshold-upper-boundary 0 \
            --threshold-measure fetch-latency --threshold-metric p95 --threshold-test percentage --threshold-max-sample-size 1 --threshold-upper-boundary 0.20 \
            --thresholds-reset
      - name: Fail when a target broke
        if: steps.perf.outcome == 'failure'
        run: |
          echo "::error::A scenario breached a target or the harness failed; see the step summary and results.json."
          exit 1
```

- [ ] **Step 4: Run and watch it pass.** `CiWorkflowTest` passes (all tests, including the DEC-PROTO prefix test,
  which reads `ci.yml` only).

- [ ] **Step 5: Mark the rows implemented.** In the umbrella spec's PERF table, set PERF-01..PERF-07 to
  `IMPLEMENTED`. Every `T` row now has a passing test and an `@Implements`/`implements:` location:
  - PERF-03: `PolitenessAuditor` → add `@Implements({"PERF-03"})` to the class;
  - PERF-04: `TargetCheck` → `@Implements({"PERF-04"})`;
  - PERF-06: `Ramp` and `MemorySampler` → `@Implements({"PERF-06"})`;
  - PERF-07: the module pom comment and `PerfBeans` → `@Implements({"PERF-07"})`;
  - PERF-01, -02, -05 (`C`): the workflow's `implements:` comment.
  `@Implements` is `io.github.mjh5153.comply.Implements` from comply-core (already on the classpath).

- [ ] **Step 6: Write `docs/runbooks/crawler-performance.md`.** Sections:
  - **What runs when:** weekly (Sunday 06:00 UTC, about 2.5 h), on demand (Actions → crawler-perf → Run workflow,
    scenario names or `weekly`, optional source count), smoke on every push (inside `platform`).
  - **Reading a run:** the step summary table; `results.json` artifact (90 days); Bencher project `comply-crawler`.
  - **Gates:** `target-breaches` > 0, `politeness-violations` > 0, `fetch-latency` p95 +20% against the previous run.
    The first cold baseline is expected to breach run-duration (spec "Expected first result").
  - **Local run:** the `java … PerfMain --mode process` command from Task 7 Step 7; container mode is CI-only.
  - **One-time setup (human):** create the Bencher project `comply-crawler`; add the repository secret
    `BENCHER_API_KEY` (GitHub → Settings → Secrets and variables → Actions). Never paste the key into a chat or file.
  - **Safety:** no cloud access; synthetic `.invalid` hosts only; the live crawler in dev is the soak test and is
    resumed separately.
  Add a "Crawler performance" link line to `docs/runbooks/operations.md`'s index if it has one; otherwise leave it.

- [ ] **Step 7: Run the module and traceability unit tests.** Perf ITs command, then traceability unit tests
  command: green. `TraceabilityIT` (rule 6 now checks the PERF rows) is proven by the `platform` CI job after the
  push (D12).

- [ ] **Step 8: Commit.**

```bash
git add .github/workflows/crawler-perf.yml platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md docs/runbooks/crawler-performance.md platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PolitenessAuditor.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/TargetCheck.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/Ramp.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/MemorySampler.java platform/comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfBeans.java
git commit -m "Run crawler perf weekly with Bencher gates and mark the PERF requirements implemented"
```

  Also stage `docs/runbooks/operations.md` if Step 6 changed it.

---

## Rollout (each step needs the human's approval)

1. **Human:** create the Bencher project `comply-crawler` and the repository secret `BENCHER_API_KEY`.
2. **Push `platform`** (fast-forward the local `platform` branch to the final commit, then push). The `platform` CI
   job runs the smoke IT.
3. **First manual run:** Actions → crawler-perf → Run workflow with `scenario: smoke` is not reportable
   (`report: false`), so run `big-artifact` first (shortest container-mode proof), then `weekly`.
4. **Read the first baseline** together: expected breach on `load-cold-1x` run-duration (about 17 min). That opens
   the parallel-host fetch spec.
