# Comply Crawler, Normalizer, and Scan Platform — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Phase 1 foundations of the allow-listed regulatory crawler, normalizer and tenant scan platform in a new `platform/` Maven reactor. Phase 1 is fully detailed below. Phases 2–5 are outlined here and each gets its own detailed plan before it starts (DEC-SPEC).

**Architecture:** Clean Architecture in a side-by-side `platform/` reactor. The Render prototype at the repository root is not touched (DEC-PROTO).
- `comply-core` holds the pure-Java domain, use cases and ports.
- `comply-adapters` implements those ports with Spring JDBC, Flyway and PostgreSQL row-level security.
- Three Spring Boot composition roots: `comply-api`, `comply-ingestion` and `comply-scan-worker`.
- `comply-traceability-check` fails the build unless every requirement ID lines up across the pinned source, spec, plan, tests and code.

**Tech Stack:**
- Java 17, Maven 3.9 (wrapper), Spring Boot 3.5.6 (parent POM for dependency and plugin management).
- Spring JDBC `JdbcClient`, Flyway, PostgreSQL 16 (Testcontainers).
- ArchUnit 1.4.1, Maven Enforcer, JUnit 5, AssertJ.
- Micrometer Tracing with the OpenTelemetry bridge, logstash-logback-encoder 8.1.
- Terraform ≥ 1.6 with the google provider 6.x, gitleaks 8.28.0 (Docker image), GitHub Actions.

**Spec (authoritative):** `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (in this worktree).
**Pinned source:** `docs/source/Comply_Crawler_Architecture_and_Claude_CLI_Prompt.md`, SHA-256 `dace825dc4419af653b9a53d083fd88a07cc0ba796ff0d82e395b3f923322d15`.

## Global Constraints

These are copied from the spec and the session decisions. Every task must respect them.

**Prototype and build layout**
- The prototype stays untouched (DEC-PROTO): root `pom.xml`, `src/`, `Dockerfile` and `render.yaml` are never modified. `PrototypeIsolationTest` enforces this.
- Java 17 (`<java.version>17</java.version>`). Parent is `org.springframework.boot:spring-boot-starter-parent:3.5.6`. groupId is `io.github.mjh5153.comply`.
- Packages:
  - core: `io.github.mjh5153.comply.<context>.(domain|application)`, where context is one of `shared`, `tenancy`, `catalog`, `rules`, `ingestion`, `review`, `scan`, `inference`, `audit`, `lifecycle`;
  - adapters: `io.github.mjh5153.comply.adapters.<tech>`;
  - runtimes: `io.github.mjh5153.comply.runtime.(api|ingestion|worker)`;
  - tooling: `io.github.mjh5153.comply.trace`;
  - the `@Implements` annotation: `io.github.mjh5153.comply.Implements`.
- `comply-core` has no dependency on Spring, JPA/Hibernate, Google, `java.net.http`, OpenTelemetry, Micrometer, or the adapter and runtime packages.

**Traceability (spec §3.3–3.4)**
- **Test naming:** every test method name starts with every requirement ID it covers, hyphens removed, joined by `_`, then a lower-camel description. Each ID is also a JUnit `@Tag("ID")`.
- **Code annotation:** production code that fulfils a requirement carries `@Implements({"ID", ...})`. SQL, Terraform, YAML and TOML files use `-- implements: ID` or `# implements: ID`. POM and XML files use `<!-- implements: ID -->`.

**Data and tenancy**
- Persistence uses Spring JDBC `JdbcClient` with explicit SQL. No JPA or Hibernate (DEC-PLAN-FIXES).
- Flyway owns the schema (ARCH-22).
- Tenant context is transaction-local: `set_config('app.tenant_id', ?, true)`.
- Every tenant table has RLS `ENABLE` and `FORCE`, and its policy uses `comply.current_tenant_id()`.
- `tenantId` comes only from the authenticated identity and never from a request body (SEC-01, INV-07).

**Logging and data minimization**
- Structured log keys are snake_case and allow-listed in `platform/data-dictionary/purpose-register.yaml`. The tenant appears in logs only as `tenant_ref`, which is an HMAC.
- Never log request bodies, query strings, tokens, raw tenant IDs, source documents, prompts or model responses (OBS-03).
- No retention durations appear in code (DATA-27).

**Safety rules**
- No live authority calls in tests. No cloud provisioning or `terraform apply`/`plan` without explicit approval (PRE-05).
- Never print or use the exposed credential. Report it only as `path:line`, SHA-256 prefix and length.
- No destructive git commands. Never use a bare `git stash` in this worktree. Preserve unrelated user changes (PRE-04).
- Commit only when the human explicitly asks (DEC-COMMIT). Commit messages never include `Co-Authored-By` or "Generated with" trailers.
- Stop at every approval gate. Silence is not approval (PROC-08).
- Never weaken a test to make the build pass (PROC-04). Mark a step done only after its test failed for the expected reason and then passed (PROC-10).

**Environment**
- Docker must be running for Testcontainers (from Task 9) and for gitleaks (Task 2).

**Standard commands**
- Platform build: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`. Before Task 1 creates the wrapper, use `mvn -B -f platform/pom.xml verify -Dcomply.phase=P1`.
- One requirement: `./platform/mvnw -B -f platform/pom.xml verify -Dgroups=SEC-03`.
- Prototype regression: `mvn -B verify` at the repository root must still report 23 tests and 0 failures.

---

## Phase roadmap

| Phase | Plan | Scope (spec §15.6) | Gate |
|---|---|---|---|
| P0 | This plan, Task 18 evidence | Discovery artifacts: the spec, its register, and the pre-flight findings | Recorded in `docs/superpowers/evidence/P0-discovery.md` |
| P1 | **This plan, Tasks 1–18** | Credential removal and gitleaks; reactor; ArchUnit and Enforcer; traceability; core kernel; tenancy and auth interfaces; Flyway, RLS and Testcontainers; outbox and audit; purpose register and lifecycle; observability; composition roots; ADRs; Terraform baseline; CI | **Phase 1 approval** |
| P2 | `2026-11-xx-…-phase-2.md` (written after P1 approval) | Source registry, `SecureFetcher`, GCS store, checks and manifests, NIST then HIPAA normalizers, drafts, ingestion job and scheduler | Phase 2 approval |
| P3 | Phase 3 plan | Validation; review, approve and publish; separation of duties; atomic publication; agent stages behind a flag | Phase 3 approval |
| P4 | Phase 4 plan | Context and scope APIs; scan API; outbox relay and drain; worker; engine; explanation behind a flag; deletion orchestration | Phase 4 approval |
| P5 | Phase 5 plan | Dashboards and alerts, load testing, recovery rehearsals, data-purpose audit, cost, SLO report | Launch approval |

## File structure (Phase 1)

```text
.gitignore                                   (modify: Terraform state/cache entries)
.gitleaks.toml  .gitleaksignore              (new)
.github/copilot-instructions.md              (modify line 524 only: literal -> ${DB_PASSWORD})
.github/workflows/ci.yml                     (modify: add `platform` job; prototype job unchanged)
docs/adr/ADR-001..ADR-011-*.md               (new)
docs/superpowers/evidence/P0-discovery.md, P1-gate.md   (new)
infra/terraform/modules/{project-services,iam,wif-github,artifact-registry,secrets,network,cloudsql,cloudrun-service,monitoring}/
infra/terraform/env/{dev,prod}/
platform/
  pom.xml  mvnw  mvnw.cmd  .mvn/wrapper/maven-wrapper.properties
  data-dictionary/purpose-register.yaml
  comply-core/            pom.xml; src/main/java/io/github/mjh5153/comply/{Implements.java, shared, tenancy, scan, audit, lifecycle, ingestion, inference}
  comply-adapters/        pom.xml; adapters/jdbc/*; resources/db/migration/V1..V4; resources/comply/logback-json.xml
  comply-api/             pom.xml; runtime/api/{ComplyApiApplication, config, security, web, observability}
  comply-ingestion/       pom.xml; runtime/ingestion/ComplyIngestionApplication
  comply-scan-worker/     pom.xml; runtime/worker/ComplyScanWorkerApplication
  comply-traceability-check/ pom.xml; trace/* (checker) + tests (architecture, hygiene, infra policy, traceability)
```

Responsibilities:
- **`trace/*`** (checker main code): parsing the register, scanning tests and code, reading reports, building the matrix. Each class does one of these jobs.
- **`adapters/jdbc/*`**: one class per port, plus `TenantScopedJdbc`, which owns the transaction-local tenant context.
- **`runtime/api/*`**: filters for authentication, body checks and request logging; configuration; controllers.

## Requirement → task map (Phase 0/1 rows; checked by traceability rule 7)

Every register row with phase `P0`, `P1` or `P1+` appears here. Later-phase rows are pending until their phase plan exists.

| Task | Requirement IDs |
|---|---|
| 1 Reactor skeleton | ARCH-03, ARCH-25, ARCH-26, TF-01, TF-02, DEC-PROTO, PRE-04 |
| 2 Credential removal + secret scanning | CUR-01, SEC-18, SEC-19, DEC-CRED, GCP-08, TF-03, PRE-01 |
| 3 Boundary enforcement | ARCH-01, ARCH-02, ARCH-04, ARCH-05, ARCH-06, ARCH-24, TEST-11, AC-13, CUR-02, PRE-02 |
| 4 Traceability: register | DEC-TRACE, PROC-02 |
| 5 Traceability: tests, code, matrix, gate | PROC-02, PROC-10, DEC-TRACE |
| 6 Core kernel | INV-06, SEC-07, DATA-36, DATA-39, TEST-01, OBS-02, FR-12 |
| 7 Tenancy and auth (core) | SEC-01, SEC-04, SEC-08, INV-07, DEC-IDP, TEST-01 |
| 8 Ports and core records | TF-04, ARCH-02, REC-01, DATA-19, DATA-20, DATA-24, DATA-27 |
| 9 Schema, roles, RLS | ARCH-22, ARCH-23, SEC-02, SEC-03, SEC-04, SEC-07, SEC-08, INV-05, INV-06, FR-12, TF-10, TEST-04, OBS-25, DATA-36 |
| 10 JDBC adapters | REL-02, OBS-25, DATA-19, DATA-20, SEC-03, SEC-04, SEC-08 |
| 11 Purpose register | DATA-01, DATA-02, DATA-03, DATA-05, DATA-21, DATA-24, DATA-27, DATA-30, DATA-41, DATA-44, DOM-05, NG-11 |
| 12 `comply-api` root | SEC-01, INV-07, SEC-04, SEC-08, ARCH-21, ARCH-22, ARCH-24, NFR-08, TF-05, TF-07, TF-08, OBS-15, REL-09 |
| 13 Observability | OBS-01, OBS-02, OBS-03, GCP-12, TF-11, DATA-21, DATA-32, FR-12 |
| 14 Ingestion + worker roots | ARCH-03, TF-06, TF-07 |
| 15 ADRs | NG-06, NG-07, NG-08, NG-09, ARCH-03, ARCH-07, ARCH-09, DATA-33, DATA-35, ING-23, GCP-13, TF-01, TF-06, DEC-IDP, PROC-06 |
| 16 Terraform baseline | GCP-01, GCP-05, GCP-08, GCP-09, GCP-10, GCP-11, GCP-13, SEC-20, SEC-21, REL-09, TF-08, PRE-05 |
| 17 CI platform job | SEC-19, TF-02, TF-05, PROC-07 |
| 18 Verification + gate | PRE-01, PRE-02, PRE-03, PRE-04, PRE-05, PROC-01, PROC-03, PROC-04, PROC-05, PROC-06, PROC-07, PROC-08, PROC-10, DATA-04, DATA-44, ARCH-08, DEC-SPEC, DEC-SSRF-RISK, DEC-COMMIT, DEC-PLAN-FIXES |

---

## Task 1: Reactor skeleton, `@Implements`, prototype isolation guard

**Files:**
- Create: `platform/pom.xml`
- Create: `platform/comply-core/pom.xml`, `platform/comply-adapters/pom.xml`, `platform/comply-api/pom.xml`, `platform/comply-ingestion/pom.xml`, `platform/comply-scan-worker/pom.xml`, `platform/comply-traceability-check/pom.xml`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/Implements.java`
- Create: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/RepoPaths.java`, `.../trace/Git.java`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReactorStructureTest.java`, `.../trace/PrototypeIsolationTest.java`
- Create: `platform/mvnw`, `platform/mvnw.cmd`, `platform/.mvn/wrapper/maven-wrapper.properties` (generated)

**Interfaces:**
- Produces:
  - `@interface io.github.mjh5153.comply.Implements { String[] value(); }`
  - `RepoPaths.repoRoot(): Path` and `RepoPaths.platformRoot(): Path`
  - `Git.run(Path dir, String... args): String`
  - System property `comply.repo.root`, set by the `comply-traceability-check` POM

- [ ] **Step 1: Create the parent POM with only the checker module (so the structure test can fail first)**

`platform/pom.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <!-- implements: ARCH-25, TF-02, TF-05 -->

    <parent>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-parent</artifactId>
        <version>3.5.6</version>
        <relativePath/>
    </parent>

    <groupId>io.github.mjh5153.comply</groupId>
    <artifactId>comply-platform</artifactId>
    <version>0.1.0-SNAPSHOT</version>
    <packaging>pom</packaging>
    <name>comply-platform</name>

    <!-- implements: ARCH-03, ARCH-26, TF-01 -->
    <modules>
        <module>comply-traceability-check</module>
    </modules>

    <properties>
        <java.version>17</java.version>
        <archunit.version>1.4.1</archunit.version>
        <logstash-logback-encoder.version>8.1</logstash-logback-encoder.version>
        <comply.phase>P1</comply.phase>
        <comply.gate>false</comply.gate>
    </properties>

    <dependencyManagement>
        <dependencies>
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-core</artifactId>
                <version>${project.version}</version>
            </dependency>
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-adapters</artifactId>
                <version>${project.version}</version>
            </dependency>
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-adapters</artifactId>
                <version>${project.version}</version>
                <type>test-jar</type>
            </dependency>
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-api</artifactId>
                <version>${project.version}</version>
            </dependency>
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-ingestion</artifactId>
                <version>${project.version}</version>
            </dependency>
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-scan-worker</artifactId>
                <version>${project.version}</version>
            </dependency>
            <dependency>
                <groupId>com.tngtech.archunit</groupId>
                <artifactId>archunit-junit5</artifactId>
                <version>${archunit.version}</version>
            </dependency>
            <dependency>
                <groupId>net.logstash.logback</groupId>
                <artifactId>logstash-logback-encoder</artifactId>
                <version>${logstash-logback-encoder.version}</version>
            </dependency>
        </dependencies>
    </dependencyManagement>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-enforcer-plugin</artifactId>
                <executions>
                    <execution>
                        <id>platform-build-hygiene</id>
                        <goals><goal>enforce</goal></goals>
                        <configuration>
                            <rules>
                                <requireJavaVersion><version>[17,)</version></requireJavaVersion>
                                <requireMavenVersion><version>[3.9,)</version></requireMavenVersion>
                                <requirePluginVersions/>
                                <banDuplicatePomDependencyVersions/>
                            </rules>
                        </configuration>
                    </execution>
                </executions>
            </plugin>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-failsafe-plugin</artifactId>
                <executions>
                    <execution>
                        <goals>
                            <goal>integration-test</goal>
                            <goal>verify</goal>
                        </goals>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
</project>
```

- [ ] **Step 2: Create the core module with the `@Implements` annotation**

`platform/comply-core/pom.xml`:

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
    <artifactId>comply-core</artifactId>
    <name>comply-core</name>

    <dependencies>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.assertj</groupId>
            <artifactId>assertj-core</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

`platform/comply-core/src/main/java/io/github/mjh5153/comply/Implements.java`:

```java
package io.github.mjh5153.comply;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks production code (or a test class whose existence is the requirement, e.g. TEST-11)
 * as fulfilling the listed requirement IDs from the spec register (Appendix A).
 * Read by comply-traceability-check from source; no runtime behaviour.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface Implements {
    String[] value();
}
```

- [ ] **Step 3: Create the remaining module POMs (empty modules for now)**

`platform/comply-adapters/pom.xml`:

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
    <artifactId>comply-adapters</artifactId>
    <name>comply-adapters</name>

    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
    </dependencies>
</project>
```

`platform/comply-api/pom.xml`, `platform/comply-ingestion/pom.xml` and `platform/comply-scan-worker/pom.xml` are identical except for `artifactId` and `name`. Use `comply-api`, `comply-ingestion` and `comply-scan-worker` respectively:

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
    <artifactId>comply-api</artifactId>
    <name>comply-api</name>

    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
        </dependency>
    </dependencies>
</project>
```

`platform/comply-traceability-check/pom.xml`:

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
    <artifactId>comply-traceability-check</artifactId>
    <name>comply-traceability-check</name>
    <description>Build-time traceability, architecture and hygiene checks. Not deployable.</description>

    <properties>
        <comply.repo.root>${project.basedir}/../..</comply.repo.root>
        <maven.deploy.skip>true</maven.deploy.skip>
    </properties>

    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.assertj</groupId>
            <artifactId>assertj-core</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <configuration>
                    <systemPropertyVariables>
                        <comply.repo.root>${comply.repo.root}</comply.repo.root>
                        <comply.phase>${comply.phase}</comply.phase>
                    </systemPropertyVariables>
                </configuration>
            </plugin>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-failsafe-plugin</artifactId>
                <configuration>
                    <systemPropertyVariables>
                        <comply.repo.root>${comply.repo.root}</comply.repo.root>
                        <comply.phase>${comply.phase}</comply.phase>
                        <comply.gate>${comply.gate}</comply.gate>
                    </systemPropertyVariables>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>
```

- [ ] **Step 4: Add the path and git helpers**

`platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/RepoPaths.java`:

```java
package io.github.mjh5153.comply.trace;

import java.nio.file.Path;

public final class RepoPaths {
    private RepoPaths() {
    }

    public static Path repoRoot() {
        String configured = System.getProperty("comply.repo.root");
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException(
                    "system property comply.repo.root is not set (configured in comply-traceability-check/pom.xml)");
        }
        return Path.of(configured).toAbsolutePath().normalize();
    }

    public static Path platformRoot() {
        return repoRoot().resolve("platform");
    }
}
```

`platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Git.java`:

```java
package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Read-only git queries used by guard tests. Never used for mutating commands. */
public final class Git {
    private Git() {
    }

    public static String run(Path dir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed (" + exit + "): " + output);
        }
        return output;
    }
}
```

- [ ] **Step 5: Write the failing structure and isolation tests**

`platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReactorStructureTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ReactorStructureTest {

    private static final List<String> APPROVED_MODULES = List.of(
            "comply-core",
            "comply-adapters",
            "comply-api",
            "comply-ingestion",
            "comply-scan-worker",
            "comply-traceability-check");

    @Test
    @Tag("ARCH-03")
    @Tag("ARCH-26")
    @Tag("TF-01")
    void ARCH03_ARCH26_TF01_reactorHasExactlyTheApprovedModules() throws Exception {
        String pom = Files.readString(RepoPaths.platformRoot().resolve("pom.xml"));
        Matcher matcher = Pattern.compile("<module>([^<]+)</module>").matcher(pom);
        List<String> modules = new ArrayList<>();
        while (matcher.find()) {
            modules.add(matcher.group(1).trim());
        }
        assertThat(modules).containsExactlyElementsOf(APPROVED_MODULES);
    }
}
```

`platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/PrototypeIsolationTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-PROTO", "PRE-04"})
class PrototypeIsolationTest {

    private static final List<String> PROTOTYPE_PATHS = List.of("pom.xml", "src", "Dockerfile", "render.yaml");

    @Test
    @Tag("DEC-PROTO")
    void DECPROTO_prototypeFilesAreUnchangedSinceTheBranchBase() throws Exception {
        Path root = RepoPaths.repoRoot();
        String baseRef = System.getProperty("comply.prototype.base-ref", "origin/main");
        String base = Git.run(root, "merge-base", "HEAD", baseRef).strip();

        List<String> diff = new ArrayList<>(List.of("diff", "--name-only", base, "--"));
        diff.addAll(PROTOTYPE_PATHS);
        String changed = Git.run(root, diff.toArray(String[]::new)).strip();

        List<String> untracked = new ArrayList<>(List.of("ls-files", "--others", "--exclude-standard", "--"));
        untracked.addAll(PROTOTYPE_PATHS);
        String added = Git.run(root, untracked.toArray(String[]::new)).strip();

        assertThat(changed).as("prototype files modified relative to %s", base).isEmpty();
        assertThat(added).as("untracked files added under prototype paths").isEmpty();
    }
}
```

- [ ] **Step 6: Run the tests and confirm the expected failure**

Run: `mvn -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected:
- FAIL in `ARCH03_ARCH26_TF01_reactorHasExactlyTheApprovedModules`: the actual list is `["comply-traceability-check"]`, so it doesn't contain exactly the approved modules.
- `DECPROTO_prototypeFilesAreUnchangedSinceTheBranchBase` PASSES.

- [ ] **Step 7: Prove the isolation guard detects changes (non-destructive)**

Run: `mvn -B -f platform/pom.xml verify -Dcomply.prototype.base-ref=HEAD~5 -Dtest=PrototypeIsolationTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. The message lists `src/main/java/io/github/mjh5153/complyapi/observability/HttpRequestLoggingFilter.java`, because the upstream request-logging commits changed `src/` after `HEAD~5`. This shows the guard sees prototype changes. Nothing is modified.

- [ ] **Step 8: Register all modules in the reactor**

In `platform/pom.xml`, replace the `<modules>` block with:

```xml
    <!-- implements: ARCH-03, ARCH-26, TF-01 -->
    <modules>
        <module>comply-core</module>
        <module>comply-adapters</module>
        <module>comply-api</module>
        <module>comply-ingestion</module>
        <module>comply-scan-worker</module>
        <module>comply-traceability-check</module>
    </modules>
```

- [ ] **Step 9: Run the tests and confirm they pass**

Run: `mvn -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. Both tests pass, and the empty modules produce "JAR will be empty" warnings only.

- [ ] **Step 10: Add the Maven wrapper (TF-02: no host Maven assumption)**

Run: `mvn -B -f platform/pom.xml -N org.apache.maven.plugins:maven-wrapper-plugin:3.3.2:wrapper -Dmaven=3.9.16`
Then: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected:
- `platform/mvnw`, `platform/mvnw.cmd` and `platform/.mvn/wrapper/maven-wrapper.properties` exist.
- BUILD SUCCESS.

- [ ] **Step 11: Confirm the prototype build is unaffected**

Run: `mvn -B verify` (repository root)
Expected: BUILD SUCCESS with `Tests run: 23, Failures: 0`.

- [ ] **Step 12: Commit (only when the human authorizes; DEC-COMMIT)**

```bash
git add platform/pom.xml platform/mvnw platform/mvnw.cmd platform/.mvn platform/comply-*/pom.xml \
  platform/comply-core/src platform/comply-traceability-check/src
git commit -m "Add platform reactor skeleton with prototype isolation guard"
```

---

## Task 2: Remove the plaintext credential and add secret scanning

**Files:**
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java`
- Create: `platform/comply-traceability-check/src/test/resources/hygiene-allowlist.txt`
- Modify: `.github/copilot-instructions.md:524` (value only)
- Create: `.gitleaks.toml`, `.gitleaksignore`
- Create: scratchpad script `remove_credential.py` (not committed)

**Interfaces:**
- Consumes: `RepoPaths.repoRoot()` and `Git.run(...)` from Task 1.
- Produces: `.gitleaks.toml` (used by CI in Task 17) and the `hygiene-allowlist.txt` format `path:line:sha256prefix12 # decision`.

- [ ] **Step 1: Write the failing hygiene test**

`RepositoryHygieneTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-18", "CUR-01", "DEC-CRED"})
class RepositoryHygieneTest {

    /** key containing password/passwd/secret assigned (= or :) to a value, optionally in a comment. */
    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)^\\s*[#;!]?\\s*[\\w.\\-]*(?:password|passwd|secret)[\\w.\\-]*\\s*[=:]\\s*(\\S+)");
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "(?i)^([\"'`]?)(\\$\\{[^}]+}|<[^>]+>|your[-_a-z]*|changeme|\\*+|\\.\\.\\.)\\1[,;]?$");
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            ".properties", ".yml", ".yaml", ".md", ".env", ".toml", ".tf", ".tfvars", ".xml", ".json",
            ".sh", ".txt", ".conf", ".ini", ".sql");

    @Test
    @Tag("SEC-18")
    @Tag("CUR-01")
    @Tag("DEC-CRED")
    @Tag("GCP-08")
    @Tag("TF-03")
    void SEC18_CUR01_DECCRED_GCP08_TF03_noPlaintextPasswordLiteralsInTrackedConfigOrDocs() throws Exception {
        Path root = RepoPaths.repoRoot();
        Set<String> allowed = allowList();
        List<String> findings = new ArrayList<>();
        for (String file : candidateFiles(root)) {
            Path path = root.resolve(file);
            if (!Files.isRegularFile(path) || Files.size(path) > 1_000_000) {
                continue;
            }
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                Matcher m = ASSIGNMENT.matcher(lines.get(i));
                if (m.find() && !PLACEHOLDER.matcher(m.group(1)).matches()) {
                    String fingerprint = file + ":" + (i + 1) + ":" + sha256Prefix(m.group(1));
                    if (!allowed.contains(fingerprint)) {
                        findings.add(fingerprint + " (length " + m.group(1).length() + ")");
                    }
                }
            }
        }
        assertThat(findings).as("password-like literals (value never printed; path:line:sha256prefix)").isEmpty();
    }

    private static List<String> candidateFiles(Path root) throws Exception {
        String tracked = Git.run(root, "ls-files");
        String untracked = Git.run(root, "ls-files", "--others", "--exclude-standard");
        return (tracked + "\n" + untracked).lines()
                .filter(f -> !f.isBlank())
                .filter(f -> TEXT_EXTENSIONS.stream().anyMatch(f::endsWith) || f.endsWith(".env"))
                .filter(f -> !f.startsWith("docs/source/"))
                .distinct()
                .collect(Collectors.toList());
    }

    private static Set<String> allowList() throws Exception {
        try (var in = RepositoryHygieneTest.class.getResourceAsStream("/hygiene-allowlist.txt")) {
            Objects.requireNonNull(in, "hygiene-allowlist.txt missing from test resources");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(l -> l.replaceAll("#.*$", "").strip())
                    .filter(l -> !l.isEmpty())
                    .collect(Collectors.toSet());
        }
    }

    private static String sha256Prefix(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest).substring(0, 12);
    }
}
```

`platform/comply-traceability-check/src/test/resources/hygiene-allowlist.txt`:

```text
# One entry per human-reviewed, non-secret literal: path:line:sha256prefix12  # decision + date
# Entries require an explicit human decision. Never add the exposed credential (DEC-CRED).
```

- [ ] **Step 2: Run the test and confirm it fails for the expected reason**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=RepositoryHygieneTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. The findings include `.github/copilot-instructions.md:524:42dd643193d2 (length 13)`. They may also include `src/main/resources/application.properties:13:3a55a1b23f27 (length 6)`. No value is printed.

- [ ] **Step 3: STOP — ask the human about `src/main/resources/application.properties:13`**

That line is in the prototype (DEC-PROTO: no changes here). It is a comment containing a 6-character literal whose hash differs from the exposed credential's. Ask the human to choose:

- **(a)** The value is not a secret. Add the line `src/main/resources/application.properties:13:3a55a1b23f27  # human decision <date>: not a secret` to `hygiene-allowlist.txt` and its gitleaks fingerprint to `.gitleaksignore` in Step 7.
- **(b)** The human edits the prototype file themselves.

Do not continue until they answer.

- [ ] **Step 4: Remove the literal without printing it**

Create `/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/remove_credential.py`:

```python
import hashlib, re, sys
path, line_no, expected_prefix = sys.argv[1], int(sys.argv[2]), sys.argv[3]
lines = open(path, encoding="utf-8").read().split("\n")
line = lines[line_no - 1]
m = re.match(r"(?i)^(\s*spring\.datasource\.password\s*=\s*)(\S+)\s*$", line)
assert m, "line does not have the expected shape; aborting without changes"
prefix = hashlib.sha256(m.group(2).encode()).hexdigest()[:12]
assert prefix == expected_prefix, "hash mismatch; aborting without changes"
lines[line_no - 1] = m.group(1) + "${DB_PASSWORD}"
open(path, "w", encoding="utf-8").write("\n".join(lines))
print(f"replaced value at {path}:{line_no} (sha256 prefix {prefix}) with ${{DB_PASSWORD}}")
```

Run: `python3 /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/remove_credential.py .github/copilot-instructions.md 524 42dd643193d2`
Expected: `replaced value at .github/copilot-instructions.md:524 (sha256 prefix 42dd643193d2) with ${DB_PASSWORD}`

- [ ] **Step 5: Run the hygiene test and confirm it passes**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=RepositoryHygieneTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS. If the human chose (a) in Step 3, the allow-list entry is present. If they chose (b), they changed the line.

- [ ] **Step 6: Add the gitleaks configuration**

`.gitleaks.toml`:

```toml
# implements: SEC-18, SEC-19, CUR-01, DEC-CRED, GCP-08
title = "comply-api-blueprint gitleaks configuration"

[extend]
useDefault = true

[[rules]]
id = "property-password-literal"
description = "Password-like configuration key assigned a literal value"
regex = '''(?i)(?:password|passwd|pwd|secret)[\w.\-]*\s*[=:]\s*([^\s$<{"'][^\s]{3,})'''
secretGroup = 1
keywords = ["password", "passwd", "pwd", "secret"]
```

- [ ] **Step 7: Scan the full history and record fingerprints of historical findings only**

Docker must be running.

Run: `docker run --rm -v "$PWD:/repo" -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --report-format json --report-path /repo/gitleaks-report.json --exit-code 0`
Then: `python3 -c "import json; [print(f['Fingerprint']) for f in json.load(open('gitleaks-report.json'))]"`
Expected: fingerprints of the form `<commit>:<file>:<rule>:<line>`. Fingerprints contain no secret values.
- The working-tree literal is gone, so the expected finding is the historical one in commit `5db1024…` at `.github/copilot-instructions.md`.
- Add the `application.properties:13` fingerprint only if the human chose (a) in Step 3.
- If any other finding appears, STOP and report it as path, line and rule.

Write `.gitleaksignore`:

```text
# Historical finding of the rotated credential (DEC-CRED). History purge is a separate human decision.
<paste each fingerprint line printed above, one per line>
```

Then delete the temporary report: `rm gitleaks-report.json`.

- [ ] **Step 8: Re-run the scan and confirm it is clean**

Run: `docker run --rm -v "$PWD:/repo" -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --exit-code 1`
Expected: `no leaks found`, exit code 0.

- [ ] **Step 9: Tell the human about rotation (no automated action)**

Report:
- the credential was removed from the working tree at `.github/copilot-instructions.md:524`;
- it is still in git history and on GitHub;
- **the human must rotate it**, and decides separately whether to purge history (DEC-CRED).

- [ ] **Step 10: Commit (only when the human authorizes)**

```bash
git add .github/copilot-instructions.md .gitleaks.toml .gitleaksignore \
  platform/comply-traceability-check/src/test
git commit -m "Remove plaintext datasource password and add secret scanning"
```

---

## Task 3: Boundary enforcement (Maven Enforcer + ArchUnit)

**Files:**
- Modify: `platform/comply-core/pom.xml` (add the banned-dependencies enforcer execution)
- Modify: `platform/comply-traceability-check/pom.xml` (add ArchUnit, plus test-scope dependencies on all modules)
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java`

**Interfaces:**
- Consumes: the module layout from Task 1.
- Produces:
  - `ArchitectureTest.CORE_PACKAGES`, the core context package list. Later tasks add rules here.
  - The package conventions that Tasks 6–14 must follow.

- [ ] **Step 1: Add test dependencies to the checker module**

In `platform/comply-traceability-check/pom.xml`, add inside `<dependencies>`:

```xml
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-api</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-ingestion</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-scan-worker</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>com.tngtech.archunit</groupId>
            <artifactId>archunit-junit5</artifactId>
            <scope>test</scope>
        </dependency>
```

- [ ] **Step 2: Write the architecture tests**

`ArchitectureTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ARCH-01", "ARCH-04", "ARCH-05", "ARCH-06", "ARCH-24", "TEST-11", "AC-13", "CUR-02"})
class ArchitectureTest {

    static final String ROOT = "io.github.mjh5153.comply";
    static final String[] CORE_PACKAGES = {
        ROOT + ".shared..", ROOT + ".tenancy..", ROOT + ".catalog..", ROOT + ".rules..",
        ROOT + ".ingestion..", ROOT + ".review..", ROOT + ".scan..", ROOT + ".inference..",
        ROOT + ".audit..", ROOT + ".lifecycle.."
    };
    static final String ADAPTERS = ROOT + ".adapters..";
    static final String RUNTIMES = ROOT + ".runtime..";
    static final String TOOLING = ROOT + ".trace..";

    private static JavaClasses classes;

    @BeforeAll
    static void importPlatformClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    @Test
    @Tag("ARCH-01")
    @Tag("ARCH-05")
    @Tag("ARCH-06")
    @Tag("TEST-11")
    @Tag("AC-13")
    void ARCH01_ARCH05_ARCH06_TEST11_AC13_coreHasNoFrameworkPersistenceOrAdapterDependencies() {
        noClasses().that().resideInAnyPackage(CORE_PACKAGES)
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..", "jakarta.persistence..", "org.hibernate..",
                        "com.google..", "java.net.http..", "io.opentelemetry..", "io.micrometer..",
                        "com.fasterxml..", ADAPTERS, RUNTIMES, TOOLING)
                .check(classes);
    }

    @Test
    @Tag("ARCH-04")
    void ARCH04_coreIsOrganizedByBoundedContextAndLayer() {
        classes().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackages(ADAPTERS, RUNTIMES, TOOLING)
                .and().doNotHaveFullyQualifiedName(Implements.class.getName())
                .should().resideInAnyPackage(CORE_PACKAGES)
                .andShould().resideInAnyPackage("..domain..", "..application..")
                .check(classes);
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("..application..")
                .allowEmptyShould(true)
                .check(classes);
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
    }

    @Test
    @Tag("ARCH-02")
    void ARCH02_portsAreInterfacesAndAdaptersNeverReachIntoRuntimes() {
        classes().that().resideInAPackage("..application.port..")
                .should().beInterfaces()
                .allowEmptyShould(true)
                .check(classes);
        noClasses().that().resideInAPackage(ADAPTERS)
                .should().dependOnClassesThat().resideInAPackage(RUNTIMES)
                .allowEmptyShould(true)
                .check(classes);
        slices().matching(ROOT + ".runtime.(*)..").should().notDependOnEachOther()
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    @Tag("ARCH-05")
    @Tag("ARCH-24")
    void ARCH05_ARCH24_domainIsImmutableAndInjectionIsConstructorOnly() {
        fields().that().areDeclaredInClassesThat().resideInAPackage("..domain..")
                .should().beFinal()
                .allowEmptyShould(true)
                .check(classes);
        noFields().should().beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
                .orShould().beAnnotatedWith("org.springframework.beans.factory.annotation.Value")
                .orShould().beAnnotatedWith("jakarta.inject.Inject")
                .allowEmptyShould(true)
                .check(classes);
        classes().that().resideInAPackage("..runtime..dto..")
                .should().beAssignableTo(Record.class)
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    @Tag("CUR-02")
    void CUR02_platformNeverUsesPrototypeCodeOrRawOutboundHttpClients() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .should().dependOnClassesThat().resideInAPackage("io.github.mjh5153.complyapi..")
                .check(classes);
        noClasses().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackage(ROOT + ".adapters.fetch..")
                .should().dependOnClassesThat().resideInAPackage("java.net.http..")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.HttpURLConnection")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.URL")
                .check(classes);
    }
}
```

- [ ] **Step 3: Run the tests**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (5 tests). Only `Implements` exists so far; core rules that would otherwise be empty use `allowEmptyShould(true)`.

- [ ] **Step 4: Prove the ArchUnit rule fails on a violation, then remove the probe**

Create the temporary file `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/ArchProbe.java`:

```java
package io.github.mjh5153.comply.shared.domain;

public final class ArchProbe {
    private final java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
}
```

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL in `ARCH01_..._coreHasNoFrameworkPersistenceOrAdapterDependencies` and `CUR02_...`, both naming `ArchProbe` → `java.net.http.HttpClient`.
Then delete `ArchProbe.java` (it is a file this task created) and re-run. Expected: PASS.

- [ ] **Step 5: Add the Maven Enforcer dependency ban to core**

In `platform/comply-core/pom.xml`, add after `</dependencies>`:

```xml
    <!-- implements: ARCH-01, ARCH-06, TEST-11, AC-13 -->
    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-enforcer-plugin</artifactId>
                <executions>
                    <execution>
                        <id>core-dependency-rule</id>
                        <goals><goal>enforce</goal></goals>
                        <configuration>
                            <rules>
                                <bannedDependencies>
                                    <searchTransitive>true</searchTransitive>
                                    <excludes>
                                        <exclude>org.springframework*:*</exclude>
                                        <exclude>jakarta.persistence*:*</exclude>
                                        <exclude>org.hibernate*:*</exclude>
                                        <exclude>com.google*:*</exclude>
                                        <exclude>io.opentelemetry*:*</exclude>
                                        <exclude>io.micrometer*:*</exclude>
                                        <exclude>com.fasterxml*:*</exclude>
                                        <exclude>io.github.mjh5153.comply:comply-adapters</exclude>
                                        <exclude>io.github.mjh5153.comply:comply-api</exclude>
                                        <exclude>io.github.mjh5153.comply:comply-ingestion</exclude>
                                        <exclude>io.github.mjh5153.comply:comply-scan-worker</exclude>
                                    </excludes>
                                    <message>comply-core must stay framework-free (ARCH-01, ARCH-06)</message>
                                </bannedDependencies>
                            </rules>
                        </configuration>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
```

- [ ] **Step 6: Prove the enforcer rule fails, then revert your own edit**

Temporarily add to the core `<dependencies>`:

```xml
        <dependency>
            <groupId>org.springframework</groupId>
            <artifactId>spring-context</artifactId>
        </dependency>
```

Run: `./platform/mvnw -B -f platform/pom.xml validate -pl comply-core`
Expected: FAIL with `comply-core must stay framework-free (ARCH-01, ARCH-06)`. The output names `org.springframework:spring-context`.
Remove that dependency block and re-run. Expected: BUILD SUCCESS.

- [ ] **Step 7: Run the full build**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS.

- [ ] **Step 8: Record the outbound-URL pre-flight finding for the P0 evidence (PRE-02)**

Run: `grep -rn "URI.create\|RestTemplate\|WebClient\|HttpClient" src/main/java | cut -c1-160`
Expected: the only caller-controlled outbound URL is `controller/ComplyController.java:53-55` → `service/impl/AsyncHttpServiceImpl.java:34`. Note the exact output for `docs/superpowers/evidence/P0-discovery.md` (Task 18). The platform side is enforced by `CUR02_platformNeverUsesPrototypeCodeOrRawOutboundHttpClients`.

- [ ] **Step 9: Commit (only when the human authorizes)**

```bash
git add platform/comply-core/pom.xml platform/comply-traceability-check/pom.xml \
  platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java
git commit -m "Enforce core dependency rule with ArchUnit and Maven Enforcer"
```

---

---

## Task 4: Traceability checker, part 1 — register, IDs, source quotes

**Files:**
- Create: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/RequirementRow.java`
- Create: `.../trace/Phase.java`, `.../trace/SpecRegister.java`, `.../trace/RegisterRules.java`, `.../trace/Hashing.java`
- Test: `.../src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java`
- Test fixtures: `.../src/test/resources/fixtures/register/spec-ok.md`, `spec-bad.md`, `source.md`

**Interfaces:**
- Consumes: `RepoPaths` (Task 1).
- Produces:
  - `record RequirementRow(String id, String phase, String quote, String specSections, String verification, String status)`, with `flatId()`, `isSessionDecision()`, `isDeferredOrRejected()` and `isImplemented()`
  - `Phase.rank(String phase): int` (`P0`=0 … `P5`=5, `P1+`=1) and `Phase.isDue(String rowPhase, String currentPhase): boolean`. `Phase.NONE` is `—`, which the spec uses for DEFERRED rows that belong to no phase; such rows are never due.
  - `SpecRegister.parse(String specMarkdown): SpecRegister`, with `rows(): List<RequirementRow>`, `recordedSourceHash(): String` and `byFlatId(): Map<String, RequirementRow>`
  - `RegisterRules.check(SpecRegister register, String sourceText, String actualSourceSha256): List<String>` (error messages, empty when valid)
  - `Hashing.sha256Hex(byte[]): String`

- [ ] **Step 1: Write the fixtures**

`src/test/resources/fixtures/register/source.md`:

```markdown
# Source
The crawler must fetch only
allow-listed sources.
Tenants are isolated.
```

`src/test/resources/fixtures/register/spec-ok.md`:

```markdown
| Field | Value |
|---|---|
| Source SHA-256 | `HASH_PLACEHOLDER_REPLACED_IN_TEST` |

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| ING-01 | P2 | The crawler must fetch only allow-listed sources. | 8 | T | PLANNED |
| SEC-01 | P1+ | Tenants are isolated. | 10.1 | T | IMPLEMENTED |
| DEC-X-Y | P1 | (session decision) | 16 | P | PLANNED |
| FUT-01 | — | (session decision) | 17 | — | DEFERRED(DEC-RESCAN) |
```

`src/test/resources/fixtures/register/spec-bad.md`:

```markdown
| Field | Value |
|---|---|
| Source SHA-256 | `0000000000000000000000000000000000000000000000000000000000000000` |

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| ING-01 | P2 | This sentence is not in the source. | 8 | T | PLANNED |
| ING-01 | P2 | Tenants are isolated. | 8 | T | PLANNED |
| SEC-0 1 | P1 | Tenants are isolated. | 10.1 | T | PLANNED |
| ABC-D1 | P1 | Tenants are isolated. | 10.1 | T | PLANNED |
| ABCD-1 | P1 | Tenants are isolated. | 10.1 | T | PLANNED |
| SEC-02 | P1 | Tenants are isolated. |  | T | PLANNED |
| SEC-03 | P1 | Tenants are isolated. | 10.1 | T | DEFERRED |
```

(`ABC-D1` and `ABCD-1` collide after hyphen removal. `SEC-0 1` contains a space, so it is not a valid row ID, and the parser reports it as a malformed register line.)

- [ ] **Step 2: Write the failing tests**

`RegisterRulesTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class RegisterRulesTest {

    private static String fixture(String name) throws Exception {
        try (var in = RegisterRulesTest.class.getResourceAsStream("/fixtures/register/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_validRegisterProducesNoErrorsAndNormalizesWrappedQuotes() throws Exception {
        String source = fixture("source.md");
        String hash = Hashing.sha256Hex(source.getBytes(StandardCharsets.UTF_8));
        SpecRegister register = SpecRegister.parse(fixture("spec-ok.md").replace("HASH_PLACEHOLDER_REPLACED_IN_TEST", hash));

        assertThat(register.rows()).extracting(RequirementRow::id)
                .containsExactly("ING-01", "SEC-01", "DEC-X-Y", "FUT-01");
        assertThat(register.byFlatId()).containsKey("DECXY");
        assertThat(RegisterRules.check(register, source, hash)).isEmpty();
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_reportsHashQuoteDuplicateMalformedCollisionSectionAndReasonErrors() throws Exception {
        String source = fixture("source.md");
        String hash = Hashing.sha256Hex(source.getBytes(StandardCharsets.UTF_8));
        SpecRegister register = SpecRegister.parse(fixture("spec-bad.md"));

        List<String> errors = RegisterRules.check(register, source, hash);

        assertThat(errors).anyMatch(e -> e.startsWith("rule 1: source hash"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 1: ING-01 quote not found"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 2: duplicate id ING-01"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 2: malformed register line") && e.contains("SEC-0 1"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 2: ABCD-1 collides with ABC-D1"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 3: SEC-02 has no spec section"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 3: SEC-03 DEFERRED/REJECTED without reason"));
    }

    @Test
    @Tag("PROC-02")
    @Tag("DEC-TRACE")
    void PROC02_DECTRACE_phaseOrderingTreatsP1PlusAsP1() {
        assertThat(Phase.rank("P0")).isZero();
        assertThat(Phase.rank("P1+")).isEqualTo(1);
        assertThat(Phase.isDue("P1+", "P1")).isTrue();
        assertThat(Phase.isDue("P2", "P1")).isFalse();
        assertThat(Phase.isDue("P0", "P1")).isTrue();
        assertThat(Phase.isDue("—", "P5")).isFalse();
    }
}
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=RegisterRulesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: COMPILATION ERROR. The compiler cannot find the symbols `SpecRegister`, `Hashing`, `RegisterRules` and `Phase`.

- [ ] **Step 4: Implement**

`RequirementRow.java`:

```java
package io.github.mjh5153.comply.trace;

public record RequirementRow(String id, String phase, String quote, String specSections, String verification,
                             String status) {

    public String flatId() {
        return id.replace("-", "");
    }

    public boolean isSessionDecision() {
        return quote.equals("(session decision)");
    }

    public boolean isDeferredOrRejected() {
        return status.startsWith("DEFERRED") || status.startsWith("REJECTED");
    }

    public boolean isImplemented() {
        return status.equals("IMPLEMENTED");
    }
}
```

`Phase.java`:

```java
package io.github.mjh5153.comply.trace;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Phase {
    /** Used by DEFERRED/REJECTED rows that belong to no phase (spec Appendix A). */
    public static final String NONE = "—";
    private static final Pattern PHASE = Pattern.compile("^P([0-5])\\+?$");

    private Phase() {
    }

    public static int rank(String phase) {
        Matcher m = PHASE.matcher(phase.strip());
        if (!m.matches()) {
            throw new IllegalArgumentException("invalid phase: " + phase);
        }
        return Integer.parseInt(m.group(1));
    }

    public static boolean isDue(String rowPhase, String currentPhase) {
        return !NONE.equals(rowPhase.strip()) && rank(rowPhase) <= rank(currentPhase);
    }
}
```

`Hashing.java`:

```java
package io.github.mjh5153.comply.trace;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class Hashing {
    private Hashing() {
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
```

`SpecRegister.java`:

```java
package io.github.mjh5153.comply.trace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SpecRegister {
    /** Six-column register row; quote may itself contain '|' only inside the third column. */
    static final Pattern ROW = Pattern.compile(
            "^\\| ([A-Z]+-[A-Z0-9-]+) \\| ([^|]*) \\| (.*) \\| ([^|]*) \\| ([^|]*) \\| ([^|]*) \\|$");
    /** Any table line that looks like an attempted register row (starts with an ID-ish token and has 6 cells). */
    private static final Pattern ROW_LIKE = Pattern.compile("^\\| ([A-Z][^|]*?) \\| (P[0-5]\\+?|[^|]*) \\|.*\\|$");
    private static final Pattern HASH = Pattern.compile("^\\| Source SHA-256 \\| `([0-9a-f]{64})` \\|$");

    private final List<RequirementRow> rows;
    private final List<String> malformedLines;
    private final String recordedSourceHash;

    private SpecRegister(List<RequirementRow> rows, List<String> malformedLines, String recordedSourceHash) {
        this.rows = List.copyOf(rows);
        this.malformedLines = List.copyOf(malformedLines);
        this.recordedSourceHash = recordedSourceHash;
    }

    public static SpecRegister parse(String markdown) {
        List<RequirementRow> rows = new ArrayList<>();
        List<String> malformed = new ArrayList<>();
        String hash = null;
        for (String line : markdown.split("\n", -1)) {
            Matcher h = HASH.matcher(line);
            if (h.matches()) {
                hash = h.group(1);
                continue;
            }
            Matcher m = ROW.matcher(line);
            if (m.matches()) {
                rows.add(new RequirementRow(m.group(1), m.group(2).strip(), m.group(3).strip(), m.group(4).strip(),
                        m.group(5).strip(), m.group(6).strip()));
            } else if (isAttemptedRow(line)) {
                malformed.add(line);
            }
        }
        return new SpecRegister(rows, malformed, hash);
    }

    private static boolean isAttemptedRow(String line) {
        Matcher m = ROW_LIKE.matcher(line);
        return m.matches() && m.group(2).strip().matches("P[0-5]\\+?") && line.chars().filter(c -> c == '|').count() >= 7;
    }

    public List<RequirementRow> rows() {
        return rows;
    }

    public List<String> malformedLines() {
        return malformedLines;
    }

    public String recordedSourceHash() {
        return recordedSourceHash;
    }

    /** First row per flattened ID (duplicates are reported by RegisterRules). */
    public Map<String, RequirementRow> byFlatId() {
        Map<String, RequirementRow> map = new LinkedHashMap<>();
        rows.forEach(r -> map.putIfAbsent(r.flatId(), r));
        return map;
    }
}
```

`RegisterRules.java`:

```java
package io.github.mjh5153.comply.trace;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Implements({"DEC-TRACE", "PROC-02"})
public final class RegisterRules {
    private static final Pattern ID = Pattern.compile("^[A-Z]+(-[A-Z0-9]+)+$");

    private RegisterRules() {
    }

    public static List<String> check(SpecRegister register, String sourceText, String actualSourceSha256) {
        List<String> errors = new ArrayList<>();
        if (!actualSourceSha256.equals(register.recordedSourceHash())) {
            errors.add("rule 1: source hash " + actualSourceSha256 + " differs from recorded "
                    + register.recordedSourceHash());
        }
        String normalizedSource = normalize(sourceText);
        Set<String> seen = new HashSet<>();
        Map<String, String> flat = new HashMap<>();
        for (String line : register.malformedLines()) {
            errors.add("rule 2: malformed register line: " + line);
        }
        for (RequirementRow row : register.rows()) {
            if (!row.isSessionDecision() && !normalizedSource.contains(normalize(row.quote()))) {
                errors.add("rule 1: " + row.id() + " quote not found in pinned source");
            }
            if (!ID.matcher(row.id()).matches()) {
                errors.add("rule 2: malformed id " + row.id());
            }
            if (!seen.add(row.id())) {
                errors.add("rule 2: duplicate id " + row.id());
            } else {
                String previous = flat.putIfAbsent(row.flatId(), row.id());
                if (previous != null) {
                    errors.add("rule 2: " + row.id() + " collides with " + previous + " after hyphen removal");
                }
            }
            if (row.specSections().isBlank()) {
                errors.add("rule 3: " + row.id() + " has no spec section");
            }
            if (row.isDeferredOrRejected() && !row.status().matches("^(DEFERRED|REJECTED)\\(.+\\)$")) {
                errors.add("rule 3: " + row.id() + " DEFERRED/REJECTED without reason");
            }
            if (Phase.NONE.equals(row.phase()) || Phase.NONE.equals(row.verification())) {
                if (!row.isDeferredOrRejected()) {
                    errors.add("rule 3: " + row.id() + " has no phase or verification but is not DEFERRED/REJECTED");
                }
            } else {
                try {
                    Phase.rank(row.phase());
                } catch (IllegalArgumentException e) {
                    errors.add("rule 2: " + row.id() + " has invalid phase " + row.phase());
                }
            }
        }
        return errors;
    }

    static String normalize(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }
}
```

- [ ] **Step 5: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=RegisterRulesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (3 tests).

- [ ] **Step 6: Commit (only when the human authorizes)**

```bash
git add platform/comply-traceability-check/src
git commit -m "Add requirement register parser and register rules"
```

---

## Task 5: Traceability checker, part 2 — tests, code, reports, plan coverage, matrix, `TraceabilityIT`

**Files:**
- Create: `.../trace/TestMethod.java`, `.../trace/TestScanner.java`, `.../trace/CodeScanner.java`, `.../trace/TestReports.java`, `.../trace/EvidenceIndex.java`, `.../trace/Traceability.java`, `.../trace/MatrixWriter.java`
- Test: `.../src/test/java/io/github/mjh5153/comply/trace/TraceabilityRulesTest.java`
- Test: `.../src/test/java/io/github/mjh5153/comply/trace/TraceabilityIT.java`
- Fixtures: `.../src/test/resources/fixtures/repo/` (a miniature repository tree, described in Step 1)

**Interfaces:**
- Consumes: `SpecRegister`, `RequirementRow`, `RegisterRules`, `Phase`, `Hashing` (Task 4); `RepoPaths` (Task 1).
- Produces:
  - `record TestMethod(String file, String className, String name, Set<String> tags)`
  - `TestScanner.scan(Path platformRoot): List<TestMethod>`
  - `CodeScanner.scan(Path repoRoot): Map<String, List<String>>`, mapping ID to `path:line` locations
  - `TestReports.read(Path platformRoot): Map<String, TestReports.Outcome>`, keyed by `className#method`, with `Outcome` one of `PASSED`, `FAILED`, `SKIPPED`
  - `EvidenceIndex.of(Path repoRoot)`, with `adrMentions(String adr, String id)`, `evidenceMentions(String id)` and `planMentions(String id)`
  - `Traceability.Result Traceability.evaluate(Path repoRoot, String currentPhase, boolean gate)`, where `Result` has `errors()` and `entries()`
  - `MatrixWriter.write(Traceability.Result, Path outDir)`, which writes `matrix.md` and `matrix.json`
  - `TraceabilityIT` (Failsafe), which writes the files to `platform/target/traceability/`

- [ ] **Step 1: Create the miniature fixture repository**

Create these files under `platform/comply-traceability-check/src/test/resources/fixtures/repo/`. Fixture `.java` files use the extension `.java.txt`, so that neither the compiler nor the real `TestScanner` run picks them up. `TestScanner` takes the source extension as a parameter.

`docs/source/source.md`:

```markdown
Tenants are isolated.
Use Flyway.
Record decisions.
```

`docs/superpowers/specs/spec.md` (the hash is computed by the test and injected in place of `HASH`):

```markdown
| Source SHA-256 | `HASH` |

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| SEC-01 | P1 | Tenants are isolated. | 10.1 | T | IMPLEMENTED |
| ARCH-22 | P1 | Use Flyway. | 5 | T | IMPLEMENTED |
| PROC-03 | P1 | Record decisions. | 16 | P | IMPLEMENTED |
| ING-01 | P2 | Tenants are isolated. | 8 | T | PLANNED |
```

`docs/superpowers/plans/plan.md`:

```markdown
| 1 | SEC-01, ARCH-22 |
```

(`PROC-03` is deliberately missing, which breaks rule 7. `ING-01` is P2, so it is pending.)

`docs/superpowers/evidence/P1-gate.md`:

```markdown
PROC-03: decision log reviewed.
```

`platform/mod/src/test/java/x/GoodTest.java.txt`:

```java
package x;

class GoodTest {
    @Test
    @Tag("SEC-01")
    void SEC01_rejectsOtherTenant() {}

    @ParameterizedTest
    @ValueSource(strings = {"a"})
    @Tag("ARCH-22")
    void ARCH22_SEC01_tagsDisagreeWithName(String s) {}

    @Test
    void noIdPrefix() {}

    @Test
    @Tag("NOPE-99")
    void NOPE99_unknownId() {}

    void helperIsNotATest() {}
}
```

`platform/mod/src/main/java/x/Impl.java.txt`:

```java
@Implements({"SEC-01", "ZZZ-01"})
class Impl {}
```

`platform/mod/src/main/resources/db/migration/V1__x.sql`:

```sql
-- implements: ARCH-22
create table t(id int);
```

`platform/mod/target/surefire-reports/TEST-x.GoodTest.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="x.GoodTest" tests="2" failures="1">
  <testcase name="SEC01_rejectsOtherTenant" classname="x.GoodTest"/>
  <testcase name="ARCH22_SEC01_tagsDisagreeWithName(String)[1]" classname="x.GoodTest">
    <failure message="boom"/>
  </testcase>
</testsuite>
```

- [ ] **Step 2: Write the failing rules test**

`TraceabilityRulesTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TraceabilityRulesTest {

    @TempDir
    static Path repo;

    @BeforeAll
    static void copyFixtureRepository() throws Exception {
        Path fixture = Path.of(TraceabilityRulesTest.class.getResource("/fixtures/repo").toURI());
        try (Stream<Path> files = Files.walk(fixture)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String relative = fixture.relativize(file).toString().replace(".java.txt", ".java");
                Path target = repo.resolve(relative);
                Files.createDirectories(target.getParent());
                Files.copy(file, target);
            }
        }
        Path source = repo.resolve("docs/source/source.md");
        String hash = Hashing.sha256Hex(Files.readAllBytes(source));
        Path spec = repo.resolve("docs/superpowers/specs/spec.md");
        Files.writeString(spec, Files.readString(spec).replace("HASH", hash), StandardCharsets.UTF_8);
    }

    private static Traceability.Result evaluate(boolean gate) throws Exception {
        return Traceability.evaluate(repo, repo.resolve("docs/superpowers/specs/spec.md"),
                repo.resolve("docs/source/source.md"), "P1", gate);
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-02")
    void DECTRACE_PROC02_reportsNamingTagUnknownIdAndPlanCoverageViolations() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 4:") && e.contains("noIdPrefix"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 4:") && e.contains("ARCH22_SEC01_tagsDisagreeWithName"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 5:") && e.contains("NOPE99"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 5:") && e.contains("ZZZ-01"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 7: PROC-03"));
        assertThat(result.errors()).noneMatch(e -> e.contains("ING-01"));
        assertThat(result.errors()).noneMatch(e -> e.contains("helperIsNotATest"));
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_implementedRowNeedsPassingTestsAndCodeOrEvidence() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.entry("SEC-01").verified()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: ARCH-22") && e.contains("FAILED"));
        assertThat(result.entry("PROC-03").verified()).isTrue();
        assertThat(result.entry("ING-01").state()).isEqualTo("pending");
        assertThat(result.entry("SEC-01").codeLocations()).anyMatch(l -> l.endsWith("Impl.java:1"));
        assertThat(result.entry("ARCH-22").codeLocations()).anyMatch(l -> l.endsWith("V1__x.sql:1"));
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_gateModeFailsDueRowsThatAreNotImplementedAndVerified() throws Exception {
        Path spec = repo.resolve("docs/superpowers/specs/spec.md");
        String original = Files.readString(spec);
        try {
            Files.writeString(spec, original.replace("| P | IMPLEMENTED |", "| P | PLANNED |"));
            assertThat(evaluate(false).errors()).noneMatch(e -> e.startsWith("gate: PROC-03"));
            assertThat(evaluate(true).errors()).anyMatch(e -> e.startsWith("gate: PROC-03"));
        } finally {
            Files.writeString(spec, original);
        }
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_matrixFilesListEveryRowWithState() throws Exception {
        Path out = repo.resolve("out");
        MatrixWriter.write(evaluate(false), out);

        assertThat(Files.readString(out.resolve("matrix.md")))
                .contains("| SEC-01 |").contains("| ING-01 |").contains("pending");
        assertThat(Files.readString(out.resolve("matrix.json")))
                .contains("\"id\": \"PROC-03\"").contains("\"state\": \"verified\"");
    }
}
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=TraceabilityRulesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: COMPILATION ERROR. The compiler cannot find the symbols `Traceability` and `MatrixWriter`.

- [ ] **Step 4: Implement the scanners**

`TestMethod.java`:

```java
package io.github.mjh5153.comply.trace;

import java.util.Set;

public record TestMethod(String file, String className, String name, Set<String> tags) {
    public String key() {
        return className + "#" + name;
    }
}
```

`TestScanner.java`:

```java
package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds JUnit test methods in src/test/java by source scanning (no class loading). */
public final class TestScanner {
    private static final Pattern METHOD = Pattern.compile(
            "((?:[ \\t]*@[\\w.]+(?:\\((?:[^()]|\\([^()]*\\))*\\))?\\s*)+)"
                    + "(?:public\\s+|protected\\s+)?(?:static\\s+)?void\\s+(\\w+)\\s*\\(");
    private static final Pattern TEST_ANNOTATION = Pattern.compile(
            "@(?:org\\.junit\\.jupiter\\.api\\.|org\\.junit\\.jupiter\\.params\\.)?(Test|ParameterizedTest|RepeatedTest)\\b");
    private static final Pattern TAG = Pattern.compile("@Tag\\(\"([^\"]+)\"\\)");
    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);

    private TestScanner() {
    }

    public static List<TestMethod> scan(Path platformRoot) throws IOException {
        List<TestMethod> result = new ArrayList<>();
        try (Stream<Path> files = Files.walk(platformRoot)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> p.toString().contains("/src/test/java/"))
                    .sorted().toList()) {
                result.addAll(scanFile(platformRoot, file));
            }
        }
        return result;
    }

    static List<TestMethod> scanFile(Path root, Path file) throws IOException {
        String text = Files.readString(file);
        Matcher pkg = PACKAGE.matcher(text);
        String simpleName = file.getFileName().toString().replace(".java", "");
        String className = pkg.find() ? pkg.group(1) + "." + simpleName : simpleName;
        List<TestMethod> methods = new ArrayList<>();
        Matcher m = METHOD.matcher(text);
        while (m.find()) {
            String annotations = m.group(1);
            if (!TEST_ANNOTATION.matcher(annotations).find()) {
                continue;
            }
            Set<String> tags = new LinkedHashSet<>();
            Matcher t = TAG.matcher(annotations);
            while (t.find()) {
                tags.add(t.group(1));
            }
            methods.add(new TestMethod(root.relativize(file).toString(), className, m.group(2), tags));
        }
        return methods;
    }
}
```

`CodeScanner.java`:

```java
package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds @Implements annotations and "implements:" comments; returns ID -> [path:line]. */
public final class CodeScanner {
    private static final Pattern ANNOTATION = Pattern.compile("@Implements\\(\\s*\\{?([^)}]*)\\}?\\s*\\)");
    private static final Pattern COMMENT = Pattern.compile("(?:--|#|<!--)\\s*implements:\\s*([A-Z0-9][A-Z0-9 ,\\-]*)");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]+)\"");
    private static final Set<String> COMMENT_EXTENSIONS = Set.of(".sql", ".tf", ".yaml", ".yml", ".toml", ".xml");
    private static final List<String> ROOTS = List.of("platform", "infra", ".gitleaks.toml", ".github/workflows");

    private CodeScanner() {
    }

    public static Map<String, List<String>> scan(Path repoRoot) throws IOException {
        Map<String, List<String>> locations = new TreeMap<>();
        for (String rootName : ROOTS) {
            Path root = repoRoot.resolve(rootName);
            if (!Files.exists(root)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(Files::isRegularFile).filter(CodeScanner::eligible).sorted().toList()) {
                    scanFile(repoRoot, file, locations);
                }
            }
        }
        return locations;
    }

    private static boolean eligible(Path file) {
        String path = file.toString();
        if (path.contains("/target/") || path.contains("/.terraform/") || path.contains("/fixtures/")) {
            return false;
        }
        return path.endsWith(".java") || COMMENT_EXTENSIONS.stream().anyMatch(path::endsWith);
    }

    private static void scanFile(Path repoRoot, Path file, Map<String, List<String>> locations) throws IOException {
        List<String> lines;
        try {
            lines = Files.readAllLines(file);
        } catch (MalformedInputException e) {
            return;
        }
        String relative = repoRoot.relativize(file).toString();
        boolean java = relative.endsWith(".java");
        for (int i = 0; i < lines.size(); i++) {
            List<String> ids = new ArrayList<>();
            if (java) {
                Matcher a = ANNOTATION.matcher(lines.get(i));
                while (a.find()) {
                    Matcher q = QUOTED.matcher(a.group(1));
                    while (q.find()) {
                        ids.add(q.group(1).strip());
                    }
                }
            } else {
                Matcher c = COMMENT.matcher(lines.get(i));
                if (c.find()) {
                    for (String id : c.group(1).split(",")) {
                        if (!id.isBlank()) {
                            ids.add(id.strip());
                        }
                    }
                }
            }
            for (String id : ids) {
                locations.computeIfAbsent(id, k -> new ArrayList<>()).add(relative + ":" + (i + 1));
            }
        }
    }
}
```

`TestReports.java`:

```java
package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Reads Surefire and Failsafe XML reports; key = className#method (parameter suffixes stripped). */
public final class TestReports {
    public enum Outcome { PASSED, FAILED, SKIPPED }

    private TestReports() {
    }

    public static Map<String, Outcome> read(Path platformRoot) throws Exception {
        Map<String, Outcome> outcomes = new HashMap<>();
        try (Stream<Path> files = Files.walk(platformRoot)) {
            for (Path file : files
                    .filter(p -> p.getFileName().toString().matches("TEST-.*\\.xml"))
                    .filter(p -> p.toString().contains("/target/surefire-reports/")
                            || p.toString().contains("/target/failsafe-reports/"))
                    .toList()) {
                readFile(file, outcomes);
            }
        }
        return outcomes;
    }

    private static void readFile(Path file, Map<String, Outcome> outcomes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = factory.newDocumentBuilder().parse(file.toFile());
        NodeList cases = doc.getElementsByTagName("testcase");
        for (int i = 0; i < cases.getLength(); i++) {
            Element tc = (Element) cases.item(i);
            String name = tc.getAttribute("name").replaceAll("[(\\[].*$", "");
            String key = tc.getAttribute("classname") + "#" + name;
            Outcome outcome = tc.getElementsByTagName("failure").getLength() > 0
                    || tc.getElementsByTagName("error").getLength() > 0 ? Outcome.FAILED
                    : tc.getElementsByTagName("skipped").getLength() > 0 ? Outcome.SKIPPED : Outcome.PASSED;
            outcomes.merge(key, outcome, (a, b) -> a == Outcome.FAILED || b == Outcome.FAILED ? Outcome.FAILED
                    : a == Outcome.SKIPPED || b == Outcome.SKIPPED ? Outcome.SKIPPED : Outcome.PASSED);
        }
    }

    static boolean exists(Path dir) throws IOException {
        return Files.isDirectory(dir);
    }
}
```

`EvidenceIndex.java`:

```java
package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Text of ADRs, evidence records and plans, for A:/P verification and plan coverage. */
public final class EvidenceIndex {
    private final Path repoRoot;
    private final String evidence;
    private final String plans;

    private EvidenceIndex(Path repoRoot, String evidence, String plans) {
        this.repoRoot = repoRoot;
        this.evidence = evidence;
        this.plans = plans;
    }

    public static EvidenceIndex of(Path repoRoot) throws IOException {
        return new EvidenceIndex(repoRoot,
                concat(repoRoot.resolve("docs/superpowers/evidence")),
                concat(repoRoot.resolve("docs/superpowers/plans")));
    }

    private static String concat(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".md")).sorted().toList()) {
                parts.add(Files.readString(f));
            }
        }
        return String.join("\n", parts);
    }

    private static boolean mentions(String text, String id) {
        return Pattern.compile("(?<![A-Z0-9-])" + Pattern.quote(id) + "(?![A-Z0-9-])").matcher(text).find();
    }

    public boolean adrMentions(String adr, String id) throws IOException {
        Path dir = repoRoot.resolve("docs/adr");
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.getFileName().toString().startsWith(adr + "-")).toList()) {
                if (mentions(Files.readString(f), id)) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean evidenceMentions(String id) {
        return mentions(evidence, id);
    }

    public boolean planMentions(String id) {
        return mentions(plans, id);
    }
}
```

- [ ] **Step 5: Implement the evaluator and the matrix writer**

`Traceability.java`:

```java
package io.github.mjh5153.comply.trace;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Implements({"DEC-TRACE", "PROC-02", "PROC-10"})
public final class Traceability {

    public record Entry(RequirementRow row, String state, List<String> tests, List<String> codeLocations,
                        boolean verified) {
    }

    public record Result(List<String> errors, Map<String, Entry> entries) {
        public Entry entry(String id) {
            return entries.get(id);
        }
    }

    private Traceability() {
    }

    public static Result evaluate(Path repoRoot, Path spec, Path source, String currentPhase, boolean gate)
            throws Exception {
        SpecRegister register = SpecRegister.parse(Files.readString(spec));
        byte[] sourceBytes = Files.readAllBytes(source);
        List<String> errors = new ArrayList<>(RegisterRules.check(
                register, new String(sourceBytes, java.nio.charset.StandardCharsets.UTF_8), Hashing.sha256Hex(sourceBytes)));
        Map<String, RequirementRow> byFlat = register.byFlatId();
        Set<String> knownIds = new LinkedHashSet<>();
        register.rows().forEach(r -> knownIds.add(r.id()));

        Path platform = repoRoot.resolve("platform");
        List<TestMethod> tests = Files.isDirectory(platform) ? TestScanner.scan(platform) : List.of();
        Map<String, List<TestMethod>> testsById = new LinkedHashMap<>();
        for (TestMethod t : tests) {
            Set<String> prefixIds = new LinkedHashSet<>();
            String[] tokens = t.name().split("_");
            int i = 0;
            for (; i < tokens.length && tokens[i].matches("[A-Z][A-Z0-9]*"); i++) {
                RequirementRow row = byFlat.get(tokens[i]);
                if (row == null) {
                    errors.add("rule 5: " + t.key() + " cites unknown id " + tokens[i]);
                } else {
                    prefixIds.add(row.id());
                }
            }
            String description = String.join("_", java.util.Arrays.copyOfRange(tokens, i, tokens.length));
            if (i == 0 || !description.matches("[a-z][A-Za-z0-9]*")) {
                errors.add("rule 4: " + t.key() + " lacks ID prefix + lowerCamel description");
            }
            for (String tag : t.tags()) {
                if (!knownIds.contains(tag)) {
                    errors.add("rule 5: " + t.key() + " tag cites unknown id " + tag);
                }
            }
            if (i > 0 && !prefixIds.equals(t.tags())) {
                errors.add("rule 4: " + t.key() + " tags " + t.tags() + " differ from name prefix " + prefixIds);
            }
            prefixIds.forEach(id -> testsById.computeIfAbsent(id, k -> new ArrayList<>()).add(t));
        }

        Map<String, List<String>> code = CodeScanner.scan(repoRoot);
        code.keySet().stream().filter(id -> !knownIds.contains(id))
                .forEach(id -> errors.add("rule 5: code cites unknown id " + id + " at " + code.get(id)));

        Map<String, TestReports.Outcome> outcomes = Files.isDirectory(platform) ? TestReports.read(platform) : Map.of();
        EvidenceIndex evidence = EvidenceIndex.of(repoRoot);

        Map<String, Entry> entries = new LinkedHashMap<>();
        for (RequirementRow row : register.rows()) {
            List<TestMethod> mapped = testsById.getOrDefault(row.id(), List.of());
            List<String> locations = code.getOrDefault(row.id(), List.of());
            List<String> problems = new ArrayList<>();
            String v = row.verification();
            if (v.equals(Phase.NONE)) {
                // DEFERRED/REJECTED with no phase: nothing to verify (RegisterRules enforces the status).
            } else if (v.equals("T")) {
                if (mapped.isEmpty()) {
                    problems.add("no test");
                }
                for (TestMethod t : mapped) {
                    TestReports.Outcome o = outcomes.get(t.key());
                    if (o != TestReports.Outcome.PASSED) {
                        problems.add(t.key() + " " + (o == null ? "NOT RUN" : o));
                    }
                }
                if (locations.isEmpty()) {
                    problems.add("no @Implements/implements: location");
                }
            } else if (v.startsWith("A:")) {
                if (!evidence.adrMentions(v.substring(2), row.id())) {
                    problems.add(v.substring(2) + " missing or does not cite " + row.id());
                }
            } else if (v.equals("C")) {
                if (locations.isEmpty() && mapped.isEmpty()) {
                    problems.add("no config check location");
                }
            } else if (v.equals("P")) {
                if (!evidence.evidenceMentions(row.id())) {
                    problems.add("no evidence record cites " + row.id());
                }
            } else {
                errors.add("rule 3: " + row.id() + " has unknown verification " + v);
            }
            boolean due = Phase.isDue(row.phase(), currentPhase);
            boolean verified = problems.isEmpty();
            if (row.isImplemented() && !verified) {
                errors.add("rule 6: " + row.id() + " IMPLEMENTED but " + String.join("; ", problems));
            }
            if (due && !row.isDeferredOrRejected() && !evidence.planMentions(row.id())) {
                errors.add("rule 7: " + row.id() + " (phase " + row.phase() + ") is not named in any plan");
            }
            if (gate && due && !row.isDeferredOrRejected() && !(row.isImplemented() && verified)) {
                errors.add("gate: " + row.id() + " is " + row.status() + (verified ? "" : " / " + problems));
            }
            String state = row.isDeferredOrRejected() ? "deferred" : !due ? "pending" : verified ? "verified" : "open";
            entries.put(row.id(), new Entry(row, state, mapped.stream().map(TestMethod::key).toList(), locations,
                    verified));
        }
        return new Result(errors, entries);
    }
}
```

`MatrixWriter.java`:

```java
package io.github.mjh5153.comply.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

public final class MatrixWriter {
    private MatrixWriter() {
    }

    public static void write(Traceability.Result result, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        StringBuilder md = new StringBuilder("# Traceability matrix\n\n")
                .append("| ID | Phase | Spec § | Verification | Status | State | Tests | Code |\n")
                .append("|---|---|---|---|---|---|---|---|\n");
        StringBuilder json = new StringBuilder("{\n  \"errors\": ")
                .append(array(result.errors())).append(",\n  \"rows\": [\n");
        int i = 0;
        for (Traceability.Entry e : result.entries().values()) {
            RequirementRow r = e.row();
            md.append("| ").append(r.id()).append(" | ").append(r.phase()).append(" | ").append(r.specSections())
                    .append(" | ").append(r.verification()).append(" | ").append(r.status()).append(" | ")
                    .append(e.state()).append(" | ").append(String.join("<br>", e.tests())).append(" | ")
                    .append(String.join("<br>", e.codeLocations())).append(" |\n");
            json.append("    {\"id\": \"").append(esc(r.id())).append("\", \"phase\": \"").append(esc(r.phase()))
                    .append("\", \"quote\": \"").append(esc(r.quote())).append("\", \"spec\": \"")
                    .append(esc(r.specSections())).append("\", \"verification\": \"").append(esc(r.verification()))
                    .append("\", \"status\": \"").append(esc(r.status())).append("\", \"state\": \"")
                    .append(e.state()).append("\", \"tests\": ").append(array(e.tests()))
                    .append(", \"code\": ").append(array(e.codeLocations())).append("}")
                    .append(++i < result.entries().size() ? ",\n" : "\n");
        }
        json.append("  ]\n}\n");
        Files.writeString(outDir.resolve("matrix.md"), md);
        Files.writeString(outDir.resolve("matrix.json"), json);
    }

    private static String array(List<String> values) {
        return values.stream().map(v -> "\"" + esc(v) + "\"").collect(Collectors.joining(", ", "[", "]"));
    }

    private static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }
}
```

- [ ] **Step 6: Run the rules tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dtest=TraceabilityRulesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (4 tests).

- [ ] **Step 7: Add the real-repository check `TraceabilityIT`**

`TraceabilityIT.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TraceabilityIT {

    static final String SPEC = "docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md";
    static final String SOURCE = "docs/source/Comply_Crawler_Architecture_and_Claude_CLI_Prompt.md";

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-02")
    void DECTRACE_PROC02_promptSpecPlanTestsAndCodeAlign() throws Exception {
        Path root = RepoPaths.repoRoot();
        String phase = System.getProperty("comply.phase", "P1");
        boolean gate = Boolean.parseBoolean(System.getProperty("comply.gate", "false"));

        Traceability.Result result = Traceability.evaluate(root, root.resolve(SPEC), root.resolve(SOURCE), phase, gate);
        MatrixWriter.write(result, RepoPaths.platformRoot().resolve("target/traceability"));

        assertThat(result.errors()).as("traceability errors (matrix: platform/target/traceability/matrix.md)").isEmpty();
    }
}
```

- [ ] **Step 8: Run the full build and confirm the real repository passes**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `platform/target/traceability/matrix.md` exists. P1 rows are `open`, because nothing is marked IMPLEMENTED yet, and P2–P5 rows are `pending`. If rule 4 or rule 5 errors appear for tests written in Tasks 1–3, fix the test names or tags, not the checker (PROC-04).

- [ ] **Step 9: Prove the real check fails on drift (non-destructive)**

Temporarily rename `DECPROTO_prototypeFilesAreUnchangedSinceTheBranchBase` to `prototypeFilesAreUnchanged` in `PrototypeIsolationTest.java`.
Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: FAIL in `TraceabilityIT` with `rule 4: io.github.mjh5153.comply.trace.PrototypeIsolationTest#prototypeFilesAreUnchanged lacks ID prefix`.
Restore the name and re-run. Expected: BUILD SUCCESS.

- [ ] **Step 10: Commit (only when the human authorizes)**

```bash
git add platform/comply-traceability-check/src
git commit -m "Add build-enforced traceability matrix"
```

---

## Task 6: Core kernel — typed IDs, content hash, scope, time types, correlation keys

**Files:**
- Create in `platform/comply-core/src/main/java/io/github/mjh5153/comply/`:
  - `shared/domain/TenantId.java`, `shared/domain/ScanId.java`, `shared/domain/SourceId.java`, `shared/domain/CatalogVersionId.java`
  - `shared/domain/ContentHash.java`, `shared/domain/Scope.java`, `shared/domain/KnownOrUnknown.java`
  - `shared/domain/SourceEffectiveTime.java`, `shared/domain/SourcePublishedTime.java`, `shared/domain/ObservedAt.java`
  - `shared/domain/RecordedInstant.java`, `shared/domain/CorrelationKey.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/KernelTypesTest.java`

**Interfaces:**
- Produces:
  - `record TenantId(UUID value)`, with `of(String)` and `toString()`, which returns the UUID. The UUID is never logged directly; logs use `tenant_ref` (Task 13).
  - `record ScanId(UUID value)` and `record CatalogVersionId(UUID value)`, each with `of(String)` and `random()`.
  - `record SourceId(String value)`, with pattern `^[a-z0-9][a-z0-9-]{1,62}$`.
  - `record ContentHash(String value)` (`sha256:` plus 64 lowercase hex), with `ContentHash.of(byte[])` and `ContentHash.parse(String)`.
  - `sealed interface Scope permits Scope.SharedCatalog, Scope.Tenant`, with `Scope.sharedCatalog()` and `Scope.tenant(TenantId)`.
  - `sealed interface KnownOrUnknown<T> permits Known, Unknown`, with `Known<T>(T value)` and `Unknown<T>(String reason)`.
  - `SourceEffectiveTime`, `SourcePublishedTime` and `ObservedAt`, each a `record X(KnownOrUnknown<Instant> value)` with `known(Instant)` and `unknown(String reason)`.
  - `record RecordedInstant(Instant value)`, which is non-null and comes from a `java.time.Clock`. Use it for RetrievedAt, ProcessedAt, ReceivedAt, AcceptedAt and EvaluatedAt via `RecordedInstant.now(Clock)`.
  - `enum CorrelationKey`, with `key()`, returning the snake_case field name.

- [ ] **Step 1: Write the failing tests**

`KernelTypesTest.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class KernelTypesTest {

    @Test
    @Tag("INV-06")
    @Tag("SEC-07")
    @Tag("FR-12")
    void INV06_SEC07_FR12_scopeIsAnExplicitTypeAndTenantScopeRequiresTenant() {
        Scope shared = Scope.sharedCatalog();
        Scope tenant = Scope.tenant(TenantId.of("8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10"));

        String described = tenant instanceof Scope.Tenant t ? "tenant:" + t.tenantId().value() : "shared";
        assertThat(shared).isInstanceOf(Scope.SharedCatalog.class);
        assertThat(described).isEqualTo("tenant:8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10");
        assertThatThrownBy(() -> Scope.tenant(null)).isInstanceOf(NullPointerException.class);
        assertThat(Scope.class.isSealed()).isTrue();
    }

    @Test
    @Tag("DATA-36")
    @Tag("TEST-01")
    void DATA36_TEST01_contentHashIsCanonicalSha256() {
        ContentHash hash = ContentHash.of("abc".getBytes(StandardCharsets.UTF_8));

        assertThat(hash.value())
                .isEqualTo("sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(ContentHash.parse(hash.value())).isEqualTo(hash);
        assertThatThrownBy(() -> ContentHash.parse("sha256:BA7816BF")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ContentHash.parse("md5:900150983cd24fb0d6963f7d28e17f72"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DATA-39")
    @Tag("TEST-01")
    void DATA39_TEST01_sourceTimesMayBeUnknownAndAreNeverDerivedFromFetchTime() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-07T10:00:00Z"), ZoneOffset.UTC);
        RecordedInstant retrievedAt = RecordedInstant.now(clock);
        SourceEffectiveTime effective = SourceEffectiveTime.unknown("authority did not state an effective date");

        assertThat(effective.value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(retrievedAt.value()).isEqualTo(Instant.parse("2026-11-07T10:00:00Z"));
        assertThat(Arrays.stream(SourceEffectiveTime.class.getDeclaredMethods()))
                .noneMatch(m -> Arrays.asList(m.getParameterTypes()).contains(RecordedInstant.class));
        assertThatThrownBy(() -> SourcePublishedTime.unknown(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(ObservedAt.known(Instant.EPOCH).value()).isEqualTo(new KnownOrUnknown.Known<>(Instant.EPOCH));
    }

    @Test
    @Tag("TEST-01")
    void TEST01_typedIdsRejectMalformedValues() {
        UUID id = UUID.fromString("0b6d1c1e-8c1e-4f43-9d55-1f0d0a7f3c21");

        assertThat(ScanId.of(id.toString()).value()).isEqualTo(id);
        assertThat(CatalogVersionId.random().value()).isNotNull();
        assertThat(SourceId.of("nist-sp-800-53-r5").value()).isEqualTo("nist-sp-800-53-r5");
        assertThatThrownBy(() -> SourceId.of("../etc")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TenantId.of("not-a-uuid")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("OBS-02")
    void OBS02_correlationKeysMatchTheSpecifiedFieldNames() {
        assertThat(Arrays.stream(CorrelationKey.values()).map(CorrelationKey::key)).containsExactly(
                "trace_id", "tenant_ref", "scan_id", "source_id", "retrieval_id", "artifact_hash",
                "catalog_version", "ruleset_version", "context_version", "scope_version", "parser_version",
                "engine_version", "prompt_version", "model_id");
    }
}
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-core -Dtest=KernelTypesTest`
Expected: COMPILATION ERROR. The compiler cannot find the symbols `Scope`, `TenantId`, `ContentHash` and the other new types.

- [ ] **Step 3: Implement the IDs and the hash**

`TenantId.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.UUID;

@Implements({"FR-12", "INV-06"})
public record TenantId(UUID value) {
    public TenantId {
        Objects.requireNonNull(value, "tenant id");
    }

    public static TenantId of(String value) {
        return new TenantId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
```

`ScanId.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.util.Objects;
import java.util.UUID;

public record ScanId(UUID value) {
    public ScanId {
        Objects.requireNonNull(value, "scan id");
    }

    public static ScanId of(String value) {
        return new ScanId(UUID.fromString(value));
    }

    public static ScanId random() {
        return new ScanId(UUID.randomUUID());
    }
}
```

`CatalogVersionId.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.util.Objects;
import java.util.UUID;

public record CatalogVersionId(UUID value) {
    public CatalogVersionId {
        Objects.requireNonNull(value, "catalog version id");
    }

    public static CatalogVersionId of(String value) {
        return new CatalogVersionId(UUID.fromString(value));
    }

    public static CatalogVersionId random() {
        return new CatalogVersionId(UUID.randomUUID());
    }
}
```

`SourceId.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.util.regex.Pattern;

public record SourceId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9][a-z0-9-]{1,62}$");

    public SourceId {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("source id must match " + FORMAT.pattern());
        }
    }

    public static SourceId of(String value) {
        return new SourceId(value);
    }
}
```

`ContentHash.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Implements({"DATA-36", "TEST-01"})
public record ContentHash(String value) {
    private static final Pattern FORMAT = Pattern.compile("^sha256:[0-9a-f]{64}$");

    public ContentHash {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("content hash must be sha256:<64 lowercase hex>");
        }
    }

    public static ContentHash of(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            return new ContentHash("sha256:" + HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static ContentHash parse(String value) {
        return new ContentHash(value);
    }
}
```

- [ ] **Step 4: Implement the scope, time and correlation types**

`Scope.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** Shared regulatory catalog vs tenant-owned data; never inferred from a nullable tenant field. */
@Implements({"INV-06", "SEC-07", "FR-12"})
public sealed interface Scope permits Scope.SharedCatalog, Scope.Tenant {

    static Scope sharedCatalog() {
        return SharedCatalog.INSTANCE;
    }

    static Scope tenant(TenantId tenantId) {
        return new Tenant(tenantId);
    }

    enum SharedCatalog implements Scope {
        INSTANCE
    }

    record Tenant(TenantId tenantId) implements Scope {
        public Tenant {
            Objects.requireNonNull(tenantId, "tenant scope requires a tenant id");
        }
    }
}
```

`KnownOrUnknown.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.util.Objects;

public sealed interface KnownOrUnknown<T> permits KnownOrUnknown.Known, KnownOrUnknown.Unknown {

    record Known<T>(T value) implements KnownOrUnknown<T> {
        public Known {
            Objects.requireNonNull(value, "known value");
        }
    }

    record Unknown<T>(String reason) implements KnownOrUnknown<T> {
        public Unknown {
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("unknown requires a reason");
            }
        }
    }
}
```

`SourceEffectiveTime.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;

/** Legal effect time as stated by the authority; never derived from fetch time (DATA-39). */
@Implements({"DATA-39"})
public record SourceEffectiveTime(KnownOrUnknown<Instant> value) {
    public SourceEffectiveTime {
        Objects.requireNonNull(value);
    }

    public static SourceEffectiveTime known(Instant instant) {
        return new SourceEffectiveTime(new KnownOrUnknown.Known<>(instant));
    }

    public static SourceEffectiveTime unknown(String reason) {
        return new SourceEffectiveTime(new KnownOrUnknown.Unknown<>(reason));
    }
}
```

`SourcePublishedTime.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;

@Implements({"DATA-39"})
public record SourcePublishedTime(KnownOrUnknown<Instant> value) {
    public SourcePublishedTime {
        Objects.requireNonNull(value);
    }

    public static SourcePublishedTime known(Instant instant) {
        return new SourcePublishedTime(new KnownOrUnknown.Known<>(instant));
    }

    public static SourcePublishedTime unknown(String reason) {
        return new SourcePublishedTime(new KnownOrUnknown.Unknown<>(reason));
    }
}
```

`ObservedAt.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.time.Instant;
import java.util.Objects;

/** When a fact was observed in the world (event time), distinct from when we received it. */
public record ObservedAt(KnownOrUnknown<Instant> value) {
    public ObservedAt {
        Objects.requireNonNull(value);
    }

    public static ObservedAt known(Instant instant) {
        return new ObservedAt(new KnownOrUnknown.Known<>(instant));
    }

    public static ObservedAt unknown(String reason) {
        return new ObservedAt(new KnownOrUnknown.Unknown<>(reason));
    }
}
```

`RecordedInstant.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** A system-recorded time (retrieved/processed/received/accepted/evaluated); always known. */
public record RecordedInstant(Instant value) {
    public RecordedInstant {
        Objects.requireNonNull(value, "recorded instant");
    }

    public static RecordedInstant now(Clock clock) {
        return new RecordedInstant(clock.instant());
    }
}
```

`CorrelationKey.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;

/** Structured-log correlation field names (spec §14). Values are opaque references only. */
@Implements({"OBS-02"})
public enum CorrelationKey {
    TRACE_ID("trace_id"),
    TENANT_REF("tenant_ref"),
    SCAN_ID("scan_id"),
    SOURCE_ID("source_id"),
    RETRIEVAL_ID("retrieval_id"),
    ARTIFACT_HASH("artifact_hash"),
    CATALOG_VERSION("catalog_version"),
    RULESET_VERSION("ruleset_version"),
    CONTEXT_VERSION("context_version"),
    SCOPE_VERSION("scope_version"),
    PARSER_VERSION("parser_version"),
    ENGINE_VERSION("engine_version"),
    PROMPT_VERSION("prompt_version"),
    MODEL_ID("model_id");

    private final String key;

    CorrelationKey(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
```

- [ ] **Step 5: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `KernelTypesTest` passes (5 tests), and `ArchitectureTest` still passes because the core has no framework dependencies and all its fields are final.

- [ ] **Step 6: Commit (only when the human authorizes)**

```bash
git add platform/comply-core/src
git commit -m "Add core kernel types: ids, content hash, scope, source times"
```

---

## Task 7: Tenancy and authentication contracts (core)

**Files:**
- Create in `platform/comply-core/src/main/java/io/github/mjh5153/comply/tenancy/`:
  - `domain/AuthenticatedPrincipal.java`, `domain/TenantContextMissingException.java`, `domain/CrossTenantAccessException.java`
  - `application/port/TenantAuthenticator.java`
  - `application/TenantContext.java`, `application/TenantGuard.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/tenancy/application/TenantContextTest.java`

**Interfaces:**
- Consumes: `TenantId` (Task 6).
- Produces:
  - `record AuthenticatedPrincipal(TenantId tenantId, String subjectRef, Set<String> roles)`. `subjectRef` is an opaque reference to the identity-provider subject.
  - `interface TenantAuthenticator { Optional<AuthenticatedPrincipal> authenticate(String bearerToken); }`, the DEC-IDP port. The production adapter for Identity Platform arrives in Phase 4.
  - `final class TenantContext`, with:
    - `static <T> T callAs(AuthenticatedPrincipal p, Supplier<T> work)`
    - `static void runAs(AuthenticatedPrincipal p, Runnable work)`
    - `static AuthenticatedPrincipal requireCurrent()`, which throws `TenantContextMissingException`
    - `static Optional<AuthenticatedPrincipal> current()`
  - `final class TenantGuard`, with `static void requireSameTenant(TenantId owner)`, which throws `CrossTenantAccessException`.

- [ ] **Step 1: Write the failing tests**

`TenantContextTest.java`:

```java
package io.github.mjh5153.comply.tenancy.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    static final TenantId TENANT_A = TenantId.of("11111111-1111-4111-8111-111111111111");
    static final TenantId TENANT_B = TenantId.of("22222222-2222-4222-8222-222222222222");
    static final AuthenticatedPrincipal ALICE = new AuthenticatedPrincipal(TENANT_A, "sub-ref-a", Set.of("analyst"));

    @Test
    @Tag("SEC-04")
    @Tag("TEST-01")
    void SEC04_TEST01_requireCurrentFailsClosedWhenNoTenantIsBound() {
        assertThatThrownBy(TenantContext::requireCurrent).isInstanceOf(TenantContextMissingException.class);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_tenantContextIsScopedToTheUnitOfWorkAndClearedAfterwards() {
        TenantId inside = TenantContext.callAs(ALICE, () -> TenantContext.requireCurrent().tenantId());

        assertThat(inside).isEqualTo(TENANT_A);
        assertThat(TenantContext.current()).isEmpty();
        assertThatThrownBy(() -> TenantContext.runAs(ALICE, () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_tenantContextCanOnlyBeBoundFromAnAuthenticatedPrincipal() {
        assertThat(Arrays.stream(TenantContext.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .filter(m -> m.getName().endsWith("As"))
                .allMatch(m -> m.getParameterTypes()[0] == AuthenticatedPrincipal.class)).isTrue();
        assertThatThrownBy(() -> new AuthenticatedPrincipal(null, "s", Set.of()))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @Tag("SEC-08")
    @Tag("TEST-01")
    void SEC08_TEST01_serviceGuardRejectsCrossTenantAccess() {
        TenantContext.runAs(ALICE, () -> {
            TenantGuard.requireSameTenant(TENANT_A);
            assertThatThrownBy(() -> TenantGuard.requireSameTenant(TENANT_B))
                    .isInstanceOf(CrossTenantAccessException.class)
                    .hasMessageNotContaining(TENANT_B.toString());
        });
        assertThatThrownBy(() -> TenantGuard.requireSameTenant(TENANT_A))
                .isInstanceOf(TenantContextMissingException.class);
    }

    @Test
    @Tag("SEC-04")
    void SEC04_nestedBindingToADifferentTenantIsRejected() {
        AuthenticatedPrincipal bob = new AuthenticatedPrincipal(TENANT_B, "sub-ref-b", Set.of());
        TenantContext.runAs(ALICE, () -> assertThatThrownBy(() -> TenantContext.runAs(bob, () -> { }))
                .isInstanceOf(CrossTenantAccessException.class));
    }
}
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-core -Dtest=TenantContextTest`
Expected: COMPILATION ERROR. The compiler cannot find the symbols `TenantContext`, `AuthenticatedPrincipal` and the related tenancy types.

- [ ] **Step 3: Implement**

`domain/AuthenticatedPrincipal.java`:

```java
package io.github.mjh5153.comply.tenancy.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Objects;
import java.util.Set;

/** The only source of a request's tenant (SEC-01, INV-07). subjectRef is opaque; no PII. */
@Implements({"SEC-01", "INV-07"})
public record AuthenticatedPrincipal(TenantId tenantId, String subjectRef, Set<String> roles) {
    public AuthenticatedPrincipal {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(subjectRef, "subjectRef");
        roles = Set.copyOf(roles);
    }
}
```

`domain/TenantContextMissingException.java`:

```java
package io.github.mjh5153.comply.tenancy.domain;

public final class TenantContextMissingException extends RuntimeException {
    public TenantContextMissingException() {
        super("no tenant context bound; refusing tenant-scoped work");
    }
}
```

`domain/CrossTenantAccessException.java`:

```java
package io.github.mjh5153.comply.tenancy.domain;

/** Message never includes tenant identifiers. */
public final class CrossTenantAccessException extends RuntimeException {
    public CrossTenantAccessException() {
        super("resource does not belong to the current tenant");
    }
}
```

`application/port/TenantAuthenticator.java`:

```java
package io.github.mjh5153.comply.tenancy.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;

/** Validates a bearer token (signature, issuer, audience, expiry) and maps the tenant claim. */
@Implements({"DEC-IDP", "SEC-01"})
public interface TenantAuthenticator {
    Optional<AuthenticatedPrincipal> authenticate(String bearerToken);
}
```

`application/TenantContext.java`:

```java
package io.github.mjh5153.comply.tenancy.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import java.util.Optional;
import java.util.function.Supplier;

/** Unit-of-work scoped tenant binding; fails closed when absent (SEC-04). */
@Implements({"SEC-04", "SEC-01", "INV-07"})
public final class TenantContext {
    private static final ThreadLocal<AuthenticatedPrincipal> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static <T> T callAs(AuthenticatedPrincipal principal, Supplier<T> work) {
        AuthenticatedPrincipal previous = CURRENT.get();
        if (previous != null && !previous.tenantId().equals(principal.tenantId())) {
            throw new CrossTenantAccessException();
        }
        CURRENT.set(principal);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public static void runAs(AuthenticatedPrincipal principal, Runnable work) {
        callAs(principal, () -> {
            work.run();
            return null;
        });
    }

    public static AuthenticatedPrincipal requireCurrent() {
        AuthenticatedPrincipal principal = CURRENT.get();
        if (principal == null) {
            throw new TenantContextMissingException();
        }
        return principal;
    }

    public static Optional<AuthenticatedPrincipal> current() {
        return Optional.ofNullable(CURRENT.get());
    }
}
```

`application/TenantGuard.java`:

```java
package io.github.mjh5153.comply.tenancy.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;

/** Service-layer defense in depth on top of RLS (SEC-08). */
@Implements({"SEC-08"})
public final class TenantGuard {
    private TenantGuard() {
    }

    public static void requireSameTenant(TenantId owner) {
        if (!TenantContext.requireCurrent().tenantId().equals(owner)) {
            throw new CrossTenantAccessException();
        }
    }
}
```

- [ ] **Step 4: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `TenantContextTest` passes (5 tests), and `ArchitectureTest` still passes. (`ThreadLocal` is a `static final` field, so the domain-fields-final rule still holds. The class lives in `application` anyway.)

- [ ] **Step 5: Commit (only when the human authorizes)**

```bash
git add platform/comply-core/src
git commit -m "Add tenant context, guard and authenticator port"
```

---

## Task 8: Core ports and P1 core records (outbox, audit, derived copies, disposition policies)

**Files:**
- Create in `platform/comply-core/src/main/java/io/github/mjh5153/comply/`:
  - `audit/domain/AuditEvent.java`, `audit/domain/AuditOutcome.java`, `audit/application/port/AuditLog.java`
  - `shared/domain/OutboxEvent.java`, `shared/application/port/OutboxWriter.java`
  - `ingestion/application/port/RawArtifactStore.java`
  - `scan/application/port/CommandPublisher.java`
  - `inference/application/port/ModelGateway.java`
  - `lifecycle/domain/DispositionPolicyId.java`, `lifecycle/application/port/DerivedCopy.java`, `lifecycle/application/DerivedCopyRegistry.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/audit/domain/CoreRecordsTest.java`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CoreRecordsPresenceTest.java`

**Interfaces:**
- Consumes: `Scope`, `TenantId`, `ContentHash`, `RecordedInstant` (Task 6).
- Produces:
  - `record AuditEvent(UUID auditId, Scope scope, String actorRef, String action, String targetType, String targetRef, String targetVersion, AuditOutcome outcome, Instant occurredAt, String traceRef)`
  - `enum AuditOutcome { SUCCEEDED, REJECTED, FAILED }`
  - `interface AuditLog { void append(AuditEvent event); }`
  - `record OutboxEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson, Instant createdAt)`, with `MAX_PAYLOAD_BYTES = 2048`
  - `interface OutboxWriter { boolean enqueue(OutboxEvent event); }`, which returns `false` when the event ID already exists (idempotent)
  - `interface RawArtifactStore { ContentHash putIfAbsent(byte[] content, String mediaType); Optional<byte[]> get(ContentHash hash); }`
  - `interface CommandPublisher { void publish(String topic, String messageJson, Map<String, String> attributes); }`
  - `interface ModelGateway { ModelResponse invoke(ModelRequest request); record ModelRequest(String promptVersion, String modelId, String inputJson, int maxOutputTokens) {} record ModelResponse(String outputJson, int inputTokens, int outputTokens) {} }`
  - `enum DispositionPolicyId { POL_REG_EVIDENCE, POL_TENANT_RESULT, POL_OPS_ATTEMPT, POL_OUTBOX, POL_AUDIT, POL_TELEMETRY }`, with `id()`, returning `"POL-REG-EVIDENCE"` and so on
  - `interface DerivedCopy { String name(); void rebuild(String fromVersion); void invalidate(String key); void purge(TenantId tenantId); }`
  - `final class DerivedCopyRegistry`, with `register(DerivedCopy)` and `all(): List<DerivedCopy>`

- [ ] **Step 1: Write the failing core tests**

`CoreRecordsTest.java`:

```java
package io.github.mjh5153.comply.audit.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class CoreRecordsTest {

    static final TenantId TENANT = TenantId.of("11111111-1111-4111-8111-111111111111");

    @Test
    @Tag("DATA-20")
    void DATA20_auditEventCarriesOnlyActorActionTargetVersionOutcomeAndReferences() {
        assertThat(Arrays.stream(AuditEvent.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("auditId", "scope", "actorRef", "action", "targetType", "targetRef",
                        "targetVersion", "outcome", "occurredAt", "traceRef");
        assertThatThrownBy(() -> new AuditEvent(UUID.randomUUID(), Scope.tenant(TENANT), "actor",
                "scan.accept", "scan", "x".repeat(201), "1", AuditOutcome.SUCCEEDED, Instant.EPOCH, "t"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("targetRef");
    }

    @Test
    @Tag("DATA-19")
    void DATA19_outboxPayloadIsBoundedAndCarriesReferencesOnly() {
        OutboxEvent ok = new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1,
                "{\"scan_id\":\"0b6d1c1e-8c1e-4f43-9d55-1f0d0a7f3c21\"}", Instant.EPOCH);

        assertThat(ok.schemaVersion()).isEqualTo(1);
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1,
                "{\"blob\":\"" + "a".repeat(OutboxEvent.MAX_PAYLOAD_BYTES) + "\"}", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2048");
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), "Scan Requested", 1, "{}", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DATA-27")
    void DATA27_dispositionIsAPolicyIdentifierWithoutCodedDurations() {
        assertThat(Arrays.stream(DispositionPolicyId.values()).map(DispositionPolicyId::id)).containsExactly(
                "POL-REG-EVIDENCE", "POL-TENANT-RESULT", "POL-OPS-ATTEMPT", "POL-OUTBOX", "POL-AUDIT",
                "POL-TELEMETRY");
        assertThat(Arrays.stream(DispositionPolicyId.class.getDeclaredFields()))
                .noneMatch(f -> f.getType().getName().startsWith("java.time"));
    }

    @Test
    @Tag("DATA-24")
    void DATA24_derivedCopiesRegisterForRebuildInvalidateAndPurge() {
        DerivedCopyRegistry registry = new DerivedCopyRegistry();
        DerivedCopy cache = new DerivedCopy() {
            @Override public String name() { return "evidence-bundle-cache"; }
            @Override public void rebuild(String fromVersion) { }
            @Override public void invalidate(String key) { }
            @Override public void purge(TenantId tenantId) { }
        };
        registry.register(cache);

        assertThat(registry.all()).containsExactly(cache);
        assertThatThrownBy(() -> registry.register(cache)).isInstanceOf(IllegalArgumentException.class);
    }
}
```

- [ ] **Step 2: Write the failing checker-side tests (ports exist, REC-01 records per phase)**

`CoreRecordsPresenceTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"REC-01", "TF-04"})
class CoreRecordsPresenceTest {

    /** REC-01 record -> (phase due, fully-qualified core type). Extended by each phase plan. */
    static final Map<String, String[]> RECORDS = Map.of(
            "Tenant", new String[] {"P1", "io.github.mjh5153.comply.shared.domain.TenantId"},
            "OutboxEvent", new String[] {"P1", "io.github.mjh5153.comply.shared.domain.OutboxEvent"},
            "AuditEvent", new String[] {"P1", "io.github.mjh5153.comply.audit.domain.AuditEvent"},
            "SourceDefinition", new String[] {"P2", "io.github.mjh5153.comply.ingestion.domain.SourceDefinition"},
            "Scan", new String[] {"P4", "io.github.mjh5153.comply.scan.domain.Scan"});

    @Test
    @Tag("REC-01")
    void REC01_coreRecordsDueInTheCurrentPhaseExist() {
        String phase = System.getProperty("comply.phase", "P1");
        List<String> missing = new ArrayList<>();
        RECORDS.forEach((name, spec) -> {
            if (Phase.isDue(spec[0], phase)) {
                try {
                    Class.forName(spec[1]);
                } catch (ClassNotFoundException e) {
                    missing.add(name + " -> " + spec[1]);
                }
            }
        });
        assertThat(missing).isEmpty();
    }

    @Test
    @Tag("TF-04")
    @Tag("ARCH-02")
    void TF04_ARCH02_backingServicesAreReachedOnlyThroughCorePortInterfaces() throws Exception {
        for (String port : List.of(
                "io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore",
                "io.github.mjh5153.comply.scan.application.port.CommandPublisher",
                "io.github.mjh5153.comply.inference.application.port.ModelGateway",
                "io.github.mjh5153.comply.shared.application.port.OutboxWriter",
                "io.github.mjh5153.comply.audit.application.port.AuditLog")) {
            assertThat(Class.forName(port).isInterface()).as(port).isTrue();
        }
    }
}
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: COMPILATION ERROR in `comply-core`. The compiler cannot find the symbols `AuditEvent`, `OutboxEvent`, `DispositionPolicyId` and `DerivedCopyRegistry`.

- [ ] **Step 4: Implement the records**

`audit/domain/AuditOutcome.java`:

```java
package io.github.mjh5153.comply.audit.domain;

public enum AuditOutcome {
    SUCCEEDED,
    REJECTED,
    FAILED
}
```

`audit/domain/AuditEvent.java`:

```java
package io.github.mjh5153.comply.audit.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Append-only accountability record: references only, never copied content (DATA-20, OBS-25). */
@Implements({"DATA-20", "OBS-25", "REC-01"})
public record AuditEvent(UUID auditId, Scope scope, String actorRef, String action, String targetType,
                         String targetRef, String targetVersion, AuditOutcome outcome, Instant occurredAt,
                         String traceRef) {
    private static final Pattern ACTION = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    public AuditEvent {
        Objects.requireNonNull(auditId, "auditId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(occurredAt, "occurredAt");
        bounded("actorRef", actorRef, 200, false);
        bounded("targetType", targetType, 64, false);
        bounded("targetRef", targetRef, 200, false);
        bounded("targetVersion", targetVersion, 64, true);
        bounded("traceRef", traceRef, 64, true);
        if (action == null || action.length() > 64 || !ACTION.matcher(action).matches()) {
            throw new IllegalArgumentException("action must be dotted lower-case, e.g. scan.accept");
        }
    }

    private static void bounded(String name, String value, int max, boolean nullable) {
        if (value == null) {
            if (nullable) {
                return;
            }
            throw new IllegalArgumentException(name + " is required");
        }
        if (value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(name + " must be 1.." + max + " characters");
        }
    }
}
```

`shared/domain/OutboxEvent.java`:

```java
package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Delivery mechanism, not the business record: small payload of references (DATA-19). */
@Implements({"DATA-19", "REC-01"})
public record OutboxEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson,
                          Instant createdAt) {
    public static final int MAX_PAYLOAD_BYTES = 2048;
    private static final Pattern TYPE = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    public OutboxEvent {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (eventType == null || !TYPE.matcher(eventType).matches()) {
            throw new IllegalArgumentException("eventType must be dotted lower-case");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1");
        }
        if (payloadJson == null || payloadJson.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("payload must be at most " + MAX_PAYLOAD_BYTES + " bytes");
        }
    }
}
```

`lifecycle/domain/DispositionPolicyId.java`:

```java
package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

/** Policy identifiers only; durations come from owner-supplied configuration (DATA-27). */
@Implements({"DATA-27"})
public enum DispositionPolicyId {
    POL_REG_EVIDENCE,
    POL_TENANT_RESULT,
    POL_OPS_ATTEMPT,
    POL_OUTBOX,
    POL_AUDIT,
    POL_TELEMETRY;

    public String id() {
        return name().replace('_', '-');
    }
}
```

`lifecycle/application/port/DerivedCopy.java`:

```java
package io.github.mjh5153.comply.lifecycle.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;

/** Every derived store is rebuildable from the authoritative record and deletable per tenant (DATA-24). */
@Implements({"DATA-24"})
public interface DerivedCopy {
    String name();

    void rebuild(String fromVersion);

    void invalidate(String key);

    void purge(TenantId tenantId);
}
```

`lifecycle/application/DerivedCopyRegistry.java`:

```java
package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import java.util.ArrayList;
import java.util.List;

@Implements({"DATA-24"})
public final class DerivedCopyRegistry {
    private final List<DerivedCopy> copies = new ArrayList<>();

    public synchronized void register(DerivedCopy copy) {
        if (copies.stream().anyMatch(c -> c.name().equals(copy.name()))) {
            throw new IllegalArgumentException("derived copy already registered: " + copy.name());
        }
        copies.add(copy);
    }

    public synchronized List<DerivedCopy> all() {
        return List.copyOf(copies);
    }
}
```

- [ ] **Step 5: Implement the ports**

`audit/application/port/AuditLog.java`:

```java
package io.github.mjh5153.comply.audit.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;

/** Append-only; adapters route by Scope (shared catalog vs tenant). No update or delete exists. */
@Implements({"OBS-25"})
public interface AuditLog {
    void append(AuditEvent event);
}
```

`shared/application/port/OutboxWriter.java`:

```java
package io.github.mjh5153.comply.shared.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;

/** Writes in the caller's transaction. Returns false when eventId already exists (REL-02). */
@Implements({"REL-02", "DATA-19"})
public interface OutboxWriter {
    boolean enqueue(OutboxEvent event);
}
```

`ingestion/application/port/RawArtifactStore.java`:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Optional;

/** Content-addressed, create-only raw store (GCS adapter in Phase 2). */
@Implements({"TF-04", "DATA-36"})
public interface RawArtifactStore {
    ContentHash putIfAbsent(byte[] content, String mediaType);

    Optional<byte[]> get(ContentHash hash);
}
```

`scan/application/port/CommandPublisher.java`:

```java
package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import java.util.Map;

/** Pub/Sub adapter in Phase 4; core never sees the client library. */
@Implements({"TF-04"})
public interface CommandPublisher {
    void publish(String topic, String messageJson, Map<String, String> attributes);
}
```

`inference/application/port/ModelGateway.java`:

```java
package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;

/** Vertex AI adapter in Phase 3; bounded tokens by contract (NFR-08). */
@Implements({"TF-04", "NFR-08"})
public interface ModelGateway {
    ModelResponse invoke(ModelRequest request);

    record ModelRequest(String promptVersion, String modelId, String inputJson, int maxOutputTokens) {
        public ModelRequest {
            if (maxOutputTokens < 1 || maxOutputTokens > 8192) {
                throw new IllegalArgumentException("maxOutputTokens must be 1..8192");
            }
        }
    }

    record ModelResponse(String outputJson, int inputTokens, int outputTokens) {
    }
}
```

- [ ] **Step 6: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS.
- `CoreRecordsTest` passes (4 tests).
- `CoreRecordsPresenceTest` passes (2 tests), because P2/P4 records are not due at P1.
- `ARCH02_portsAreInterfacesAndAdaptersNeverReachIntoRuntimes` now checks real ports and passes.

- [ ] **Step 7: Prove REC-01 tracks phases**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P2 -Dtest=CoreRecordsPresenceTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL in `REC01_coreRecordsDueInTheCurrentPhaseExist`, listing `SourceDefinition -> io.github.mjh5153.comply.ingestion.domain.SourceDefinition`. The P2 record is due and missing. Nothing needs restoring.

- [ ] **Step 8: Commit (only when the human authorizes)**

```bash
git add platform/comply-core/src platform/comply-traceability-check/src
git commit -m "Add core ports, audit and outbox records, disposition policies"
```

---

---

## Task 9: Schema, database roles and row-level security (Flyway + Testcontainers)

**Files:**
- Modify: `platform/comply-adapters/pom.xml` (JDBC, Flyway, PostgreSQL, Testcontainers, test-jar)
- Create: `platform/comply-adapters/src/main/resources/db/migration/V1__roles_functions_domains.sql`
- Create: `.../db/migration/V2__tenant.sql`, `V3__audit_events.sql`, `V4__outbox.sql`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/PostgresTestDatabase.java` (shared through the test-jar)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java`

**Interfaces:**
- Consumes: `TenantId` (Task 6).
- Produces:
  - Schema `comply`, created by Flyway (`schemas=comply`). It contains:
    - tables `comply.tenant`, `comply.tenant_audit_event`, `comply.catalog_audit_event`, `comply.outbox_event`;
    - function `comply.current_tenant_id()`, domain `comply.content_hash` and trigger function `comply.reject_mutation()`.
  - Group roles (NOLOGIN): `api_rw`, `worker_rw`, `ingestion_rw`, `publisher`, `migrator`.
  - `PostgresTestDatabase.get()`, with:
    - `superuser(): Login`
    - `loginAs(String groupRole): Login`, which creates a fresh LOGIN member role with a random password
    - `admin(): JdbcClient`
    - `seedTenant(TenantId, String status)`
    - `seedTenantAudit(TenantId): UUID`
  - `record Login(String url, String username, String password)`, with `dataSource()`.

- [ ] **Step 1: Add the dependencies**

Replace the `<dependencies>` section of `platform/comply-adapters/pom.xml` and add a `<build>` section:

```xml
    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-jdbc</artifactId>
        </dependency>
        <dependency>
            <groupId>org.flywaydb</groupId>
            <artifactId>flyway-core</artifactId>
        </dependency>
        <dependency>
            <groupId>org.flywaydb</groupId>
            <artifactId>flyway-database-postgresql</artifactId>
        </dependency>
        <dependency>
            <groupId>org.postgresql</groupId>
            <artifactId>postgresql</artifactId>
            <scope>runtime</scope>
        </dependency>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.assertj</groupId>
            <artifactId>assertj-core</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.testcontainers</groupId>
            <artifactId>postgresql</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.testcontainers</groupId>
            <artifactId>junit-jupiter</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-jar-plugin</artifactId>
                <executions>
                    <execution>
                        <goals><goal>test-jar</goal></goals>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
```

The Spring Boot parent manages the versions of Flyway, the PostgreSQL driver and Testcontainers. Do not pin them here.

- [ ] **Step 2: Write the shared test database**

`PostgresTestDatabase.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** One PostgreSQL 16 container per JVM, migrated once. Superuser bypasses RLS: use loginAs(...) for RLS tests. */
@Implements({"TEST-04", "TF-10"})
public final class PostgresTestDatabase {
    private static final Set<String> GROUP_ROLES = Set.of("api_rw", "worker_rw", "ingestion_rw", "publisher");
    private static final PostgreSQLContainer<?> CONTAINER =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));
    private static PostgresTestDatabase instance;

    public record Login(String url, String username, String password) {
        public DataSource dataSource() {
            return new DriverManagerDataSource(url, username, password);
        }
    }

    private PostgresTestDatabase() {
    }

    public static synchronized PostgresTestDatabase get() {
        if (instance == null) {
            CONTAINER.start();
            Flyway.configure()
                    .dataSource(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword())
                    .schemas("comply")
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();
            instance = new PostgresTestDatabase();
        }
        return instance;
    }

    public Login superuser() {
        return new Login(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword());
    }

    public JdbcClient admin() {
        return JdbcClient.create(superuser().dataSource());
    }

    /** Creates a fresh LOGIN role that is a member of the given NOLOGIN group role. */
    public Login loginAs(String groupRole) {
        if (!GROUP_ROLES.contains(groupRole)) {
            throw new IllegalArgumentException("unknown group role " + groupRole);
        }
        String name = groupRole + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String secret = UUID.randomUUID().toString();
        admin().sql("CREATE ROLE " + name + " LOGIN PASSWORD '" + secret + "' IN ROLE " + groupRole).update();
        return new Login(CONTAINER.getJdbcUrl(), name, secret);
    }

    public void seedTenant(TenantId tenantId, String status) {
        admin().sql("insert into comply.tenant (tenant_id, status) values (:t, :s) on conflict do nothing")
                .param("t", tenantId.value()).param("s", status).update();
    }

    public UUID seedTenantAudit(TenantId tenantId) {
        UUID auditId = UUID.randomUUID();
        admin().sql("""
                insert into comply.tenant_audit_event
                  (tenant_id, audit_id, actor_ref, action, target_type, target_ref, outcome, occurred_at)
                values (:t, :a, 'seed', 'tenant.seed', 'tenant', 'seed', 'SUCCEEDED', :at)""")
                .param("t", tenantId.value()).param("a", auditId)
                .param("at", OffsetDateTime.now(ZoneOffset.UTC)).update();
        return auditId;
    }
}
```

- [ ] **Step 3: Write the failing schema tests**

`SchemaIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class SchemaIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final Set<String> SHARED_TABLES = Set.of("catalog_audit_event", "flyway_schema_history");
    static final String INSERT_OUTBOX = """
            insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
            values (:t, :e, 'scan.requested', 1, '{}'::jsonb, now())""";

    record KeyConstraint(String table, String name, String type, List<String> columns) {
    }

    static <T> T inTenant(Login login, TenantId tenant, Function<JdbcClient, T> work) {
        DataSource ds = login.dataSource();
        JdbcClient jdbc = JdbcClient.create(ds);
        return new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :t, true)").param("t", tenant.toString())
                    .query(String.class).single();
            return work.apply(jdbc);
        });
    }

    static List<String> tables() {
        return DB.admin().sql("""
                select table_name from information_schema.tables
                where table_schema = 'comply' and table_type = 'BASE TABLE' order by 1""")
                .query(String.class).list();
    }

    static List<String> tenantTables() {
        return DB.admin().sql("""
                select table_name from information_schema.columns
                where table_schema = 'comply' and column_name = 'tenant_id' order by 1""")
                .query(String.class).list();
    }

    @Test
    @Tag("ARCH-22")
    @Tag("TF-10")
    @Tag("TEST-04")
    void ARCH22_TF10_TEST04_flywayMigratesAFreshPostgresContainerAndNoOrmIsPresent() {
        List<String> versions = DB.admin()
                .sql("select version from comply.flyway_schema_history where success order by installed_rank")
                .query(String.class).list();

        assertThat(versions).containsExactly("1", "2", "3", "4");
        assertThatThrownBy(() -> Class.forName("org.hibernate.Session")).isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName("jakarta.persistence.EntityManager"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    @Tag("SEC-02")
    @Tag("INV-05")
    void SEC02_INV05_everyTableIsTenantScopedOrDeclaredSharedAndTenantKeysIncludeTenantId() {
        List<String> tenantTables = tenantTables();
        assertThat(tables()).allSatisfy(t -> assertThat(tenantTables.contains(t) || SHARED_TABLES.contains(t))
                .as("table %s must have tenant_id or be declared shared", t).isTrue());

        List<KeyConstraint> keys = DB.admin().sql("""
                select rel.relname as tbl, con.conname as name, con.contype::text as type,
                       array(select att.attname::text from unnest(con.conkey) k
                             join pg_attribute att on att.attrelid = con.conrelid and att.attnum = k) as cols
                from pg_constraint con
                join pg_class rel on rel.oid = con.conrelid
                join pg_namespace n on n.oid = rel.relnamespace
                where n.nspname = 'comply' and con.contype in ('p', 'u', 'f')""")
                .query((rs, i) -> new KeyConstraint(rs.getString("tbl"), rs.getString("name"), rs.getString("type"),
                        Arrays.asList((String[]) rs.getArray("cols").getArray())))
                .list();

        assertThat(keys).filteredOn(k -> tenantTables.contains(k.table()))
                .isNotEmpty()
                .allSatisfy(k -> assertThat(k.columns()).as(k.name()).contains("tenant_id"));
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    @Tag("INV-05")
    @Tag("FR-12")
    void ARCH23_SEC03_INV05_FR12_everyTenantTableEnablesAndForcesTenantRowLevelSecurity() {
        List<String> tenantTables = tenantTables();
        List<String> protectedTables = DB.admin().sql("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'comply' and c.relkind = 'r' and c.relrowsecurity and c.relforcerowsecurity
                  and exists (select 1 from pg_policies p
                              where p.schemaname = 'comply' and p.tablename = c.relname
                                and p.qual like '%current_tenant_id()%'
                                and coalesce(p.with_check, p.qual) like '%current_tenant_id()%')""")
                .query(String.class).list();

        assertThat(protectedTables).containsExactlyInAnyOrderElementsOf(tenantTables);
    }

    @Test
    @Tag("SEC-04")
    @Tag("TEST-04")
    void SEC04_TEST04_withoutTenantContextTheApplicationRoleSeesNothingAndCannotWrite() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        DB.seedTenantAudit(tenant);
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());

        assertThat(api.sql("select count(*) from comply.tenant_audit_event where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single()).isZero();
        assertThatThrownBy(() -> api.sql(INSERT_OUTBOX).param("t", tenant.value()).param("e", UUID.randomUUID())
                .update()).isInstanceOf(DataAccessException.class).hasMessageContaining("row-level security");
    }

    @Test
    @Tag("SEC-08")
    @Tag("SEC-03")
    @Tag("TEST-04")
    void SEC08_SEC03_TEST04_repositoryLayerCannotReadOrWriteAnotherTenantsRows() {
        TenantId a = new TenantId(UUID.randomUUID());
        TenantId b = new TenantId(UUID.randomUUID());
        DB.seedTenant(a, "ACTIVE");
        DB.seedTenant(b, "ACTIVE");
        DB.seedTenantAudit(a);
        DB.seedTenantAudit(b);
        Login api = DB.loginAs("api_rw");

        long visibleB = inTenant(api, a, jdbc -> jdbc
                .sql("select count(*) from comply.tenant_audit_event where tenant_id = :b")
                .param("b", b.value()).query(Long.class).single());
        List<UUID> visibleTenants = inTenant(api, a, jdbc -> jdbc
                .sql("select distinct tenant_id from comply.tenant_audit_event").query(UUID.class).list());

        assertThat(visibleB).isZero();
        assertThat(visibleTenants).containsExactly(a.value());
        assertThatThrownBy(() -> inTenant(api, a, jdbc -> jdbc.sql(INSERT_OUTBOX)
                .param("t", b.value()).param("e", UUID.randomUUID()).update()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("row-level security");
    }

    @Test
    @Tag("OBS-25")
    void OBS25_auditTablesRejectUpdateDeleteAndTruncateEvenForTheSuperuser() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        UUID auditId = DB.seedTenantAudit(tenant);

        assertThatThrownBy(() -> DB.admin().sql("update comply.tenant_audit_event set outcome = 'FAILED' where audit_id = :a")
                .param("a", auditId).update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> DB.admin().sql("delete from comply.tenant_audit_event where audit_id = :a")
                .param("a", auditId).update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.tenant_audit_event").update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.catalog_audit_event").update())
                .hasMessageContaining("append-only");
    }

    @Test
    @Tag("INV-06")
    @Tag("SEC-07")
    void INV06_SEC07_sharedCatalogAuditHasNoTenantColumnAndTenantRolesCannotWriteIt() {
        List<String> catalogColumns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'catalog_audit_event'""").query(String.class).list();
        String tenantIdNullable = DB.admin().sql("""
                select is_nullable from information_schema.columns
                where table_schema = 'comply' and table_name = 'tenant_audit_event' and column_name = 'tenant_id'""")
                .query(String.class).single();
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());

        assertThat(catalogColumns).doesNotContain("tenant_id");
        assertThat(tenantIdNullable).isEqualTo("NO");
        assertThatThrownBy(() -> api.sql("""
                insert into comply.catalog_audit_event
                  (audit_id, actor_ref, action, target_type, target_ref, outcome, occurred_at)
                values (gen_random_uuid(), 'x', 'catalog.publish', 'catalog', 'x', 'SUCCEEDED', now())""").update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
    }

    @Test
    @Tag("DATA-36")
    void DATA36_contentHashDomainAcceptsOnlyCanonicalSha256() {
        String valid = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

        assertThat(DB.admin().sql("select cast(:v as comply.content_hash)").param("v", valid)
                .query(String.class).single()).isEqualTo(valid);
        assertThatThrownBy(() -> DB.admin().sql("select cast(:v as comply.content_hash)")
                .param("v", valid.toUpperCase()).query(String.class).single())
                .hasMessageContaining("content_hash");
    }
}
```

- [ ] **Step 4: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters -am -Dit.test=SchemaIT`
Expected: FAIL. Flyway reports `Found non-empty schema(s) "comply" but no schema history table` or `No migrations found`, and every test errors during class initialization. (Docker must be running. If it is not, Testcontainers fails with `Could not find a valid Docker environment`. Start Docker; that failure is not the expected one.)

- [ ] **Step 5: Write the migrations**

`V1__roles_functions_domains.sql`:

```sql
-- implements: ARCH-22, ARCH-23, SEC-04, DATA-36, OBS-25
-- Group roles are NOLOGIN; deployment users (Terraform, Task 16) are granted membership.
DO $$
DECLARE
    r text;
BEGIN
    FOREACH r IN ARRAY ARRAY['api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator'] LOOP
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('CREATE ROLE %I NOLOGIN', r);
        END IF;
    END LOOP;
END
$$;

GRANT USAGE ON SCHEMA comply TO api_rw, worker_rw, ingestion_rw, publisher;

-- Transaction-local tenant context; NULL (fail closed) when unset or reset to ''.
CREATE FUNCTION comply.current_tenant_id() RETURNS uuid
    LANGUAGE sql STABLE
AS $$ SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid $$;

CREATE DOMAIN comply.content_hash AS text
    CONSTRAINT content_hash_format CHECK (VALUE ~ '^sha256:[0-9a-f]{64}$');

CREATE FUNCTION comply.reject_mutation() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'comply: % on %.% rejected: audit tables are append-only', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END
$$;
```

`V2__tenant.sql`:

```sql
-- implements: SEC-02, SEC-03, INV-05, FR-12, REC-01
CREATE TABLE comply.tenant (
    tenant_id uuid PRIMARY KEY,
    status    text NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETION_REQUESTED'))
);

ALTER TABLE comply.tenant ENABLE ROW LEVEL SECURITY;
ALTER TABLE comply.tenant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON comply.tenant
    USING (tenant_id = comply.current_tenant_id())
    WITH CHECK (tenant_id = comply.current_tenant_id());

GRANT SELECT ON comply.tenant TO api_rw, worker_rw;
```

`V3__audit_events.sql`:

```sql
-- implements: OBS-25, DATA-20, INV-06, SEC-07, SEC-02, SEC-03, REC-01
CREATE TABLE comply.tenant_audit_event (
    tenant_id      uuid        NOT NULL REFERENCES comply.tenant (tenant_id),
    audit_id       uuid        NOT NULL,
    actor_ref      text        NOT NULL CHECK (length(actor_ref) BETWEEN 1 AND 200),
    action         text        NOT NULL CHECK (length(action) <= 64 AND action ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    target_type    text        NOT NULL CHECK (length(target_type) BETWEEN 1 AND 64),
    target_ref     text        NOT NULL CHECK (length(target_ref) BETWEEN 1 AND 200),
    target_version text                 CHECK (length(target_version) BETWEEN 1 AND 64),
    outcome        text        NOT NULL CHECK (outcome IN ('SUCCEEDED', 'REJECTED', 'FAILED')),
    occurred_at    timestamptz NOT NULL,
    trace_ref      text                 CHECK (length(trace_ref) BETWEEN 1 AND 64),
    PRIMARY KEY (tenant_id, audit_id)
);

ALTER TABLE comply.tenant_audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE comply.tenant_audit_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON comply.tenant_audit_event
    USING (tenant_id = comply.current_tenant_id())
    WITH CHECK (tenant_id = comply.current_tenant_id());

-- Shared-catalog accountability (source changes, validation, approval, publication): no tenant column.
CREATE TABLE comply.catalog_audit_event (
    audit_id       uuid        PRIMARY KEY,
    actor_ref      text        NOT NULL CHECK (length(actor_ref) BETWEEN 1 AND 200),
    action         text        NOT NULL CHECK (length(action) <= 64 AND action ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    target_type    text        NOT NULL CHECK (length(target_type) BETWEEN 1 AND 64),
    target_ref     text        NOT NULL CHECK (length(target_ref) BETWEEN 1 AND 200),
    target_version text                 CHECK (length(target_version) BETWEEN 1 AND 64),
    outcome        text        NOT NULL CHECK (outcome IN ('SUCCEEDED', 'REJECTED', 'FAILED')),
    occurred_at    timestamptz NOT NULL,
    trace_ref      text                 CHECK (length(trace_ref) BETWEEN 1 AND 64)
);

CREATE TRIGGER tenant_audit_event_append_only
    BEFORE UPDATE OR DELETE ON comply.tenant_audit_event
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER tenant_audit_event_no_truncate
    BEFORE TRUNCATE ON comply.tenant_audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_audit_event_append_only
    BEFORE UPDATE OR DELETE ON comply.catalog_audit_event
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_audit_event_no_truncate
    BEFORE TRUNCATE ON comply.catalog_audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

GRANT SELECT, INSERT ON comply.tenant_audit_event TO api_rw, worker_rw;
GRANT SELECT, INSERT ON comply.catalog_audit_event TO ingestion_rw, publisher;
GRANT SELECT ON comply.catalog_audit_event TO api_rw;
```

`V4__outbox.sql`:

```sql
-- implements: DATA-19, REL-02, SEC-02, SEC-03, REC-01
CREATE TABLE comply.outbox_event (
    tenant_id      uuid        NOT NULL REFERENCES comply.tenant (tenant_id),
    event_id       uuid        NOT NULL,
    event_type     text        NOT NULL CHECK (event_type ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    schema_version integer     NOT NULL CHECK (schema_version >= 1),
    payload        jsonb       NOT NULL CHECK (octet_length(payload::text) <= 2048),
    created_at     timestamptz NOT NULL,
    published_at   timestamptz,
    PRIMARY KEY (tenant_id, event_id)
);

ALTER TABLE comply.outbox_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE comply.outbox_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON comply.outbox_event
    USING (tenant_id = comply.current_tenant_id())
    WITH CHECK (tenant_id = comply.current_tenant_id());

GRANT SELECT, INSERT ON comply.outbox_event TO api_rw, worker_rw;
GRANT UPDATE (published_at) ON comply.outbox_event TO worker_rw;
```

- [ ] **Step 6: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters -am -Dit.test=SchemaIT`
Expected: PASS (8 tests).

- [ ] **Step 7: Prove the RLS test detects a missing `FORCE` (non-destructive)**

Temporarily delete the line `ALTER TABLE comply.outbox_event FORCE ROW LEVEL SECURITY;` from `V4__outbox.sql`. The container is fresh on every JVM, so editing an unreleased migration is safe here.
Run the same command.
Expected: FAIL in `ARCH23_SEC03_INV05_FR12_everyTenantTableEnablesAndForcesTenantRowLevelSecurity`. The protected-table list lacks `outbox_event`.
Restore the line and re-run. Expected: PASS.

- [ ] **Step 8: Run the full platform build**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `ArchitectureTest` still passes, and `TraceabilityIT` reports no rule 4 or rule 5 errors.

- [ ] **Step 9: Commit (only when the human authorizes)**

```bash
git add platform/comply-adapters
git commit -m "Add Flyway schema with roles, tenant RLS and append-only audit"
```

---

## Task 10: JDBC adapters — tenant-scoped transactions, outbox writer, audit log, tenant directory

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/tenancy/domain/TenantStatus.java`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/tenancy/application/port/TenantDirectory.java`
- Create in `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/`:
  - `TenantScopedJdbc.java`, `JdbcOutboxWriter.java`, `JdbcAuditLog.java`, `JdbcTenantDirectory.java`, `JdbcAdapters.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcAdaptersIT.java`

**Interfaces:**
- Consumes:
  - `OutboxWriter`, `OutboxEvent`, `AuditLog`, `AuditEvent` (Task 8)
  - `TenantContext`, `TenantGuard` (Task 7)
  - `PostgresTestDatabase` (Task 9)
- Produces:
  - `enum TenantStatus { ACTIVE, SUSPENDED, DELETION_REQUESTED }`
  - `interface TenantDirectory { Optional<TenantStatus> statusOf(TenantId tenantId); }`
  - `TenantScopedJdbc(JdbcClient, PlatformTransactionManager)`, with `<T> T inCurrentTenant(Supplier<T> work)`, which sets `app.tenant_id` transaction-locally from `TenantContext.requireCurrent()`
  - `JdbcOutboxWriter(JdbcClient)` (it must run inside `inCurrentTenant`), `JdbcAuditLog(JdbcClient)` and `JdbcTenantDirectory(TenantScopedJdbc, JdbcClient)`
  - `@Configuration JdbcAdapters`, which publishes these as beans for the runtimes

- [ ] **Step 1: Write the failing tests**

`JdbcAdaptersIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class JdbcAdaptersIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    TenantId a;
    TenantId b;
    AuthenticatedPrincipal alice;
    JdbcClient jdbc;
    TenantScopedJdbc scoped;

    @BeforeEach
    void apiRoleWiring() {
        a = new TenantId(UUID.randomUUID());
        b = new TenantId(UUID.randomUUID());
        DB.seedTenant(a, "ACTIVE");
        DB.seedTenant(b, "SUSPENDED");
        alice = new AuthenticatedPrincipal(a, "sub-ref-a", Set.of());
        DataSource ds = DB.loginAs("api_rw").dataSource();
        jdbc = JdbcClient.create(ds);
        scoped = new TenantScopedJdbc(jdbc, new DataSourceTransactionManager(ds));
    }

    OutboxEvent event(TenantId tenant, UUID id) {
        return new OutboxEvent(tenant, id, "scan.requested", 1, "{\"scan_id\":\"" + UUID.randomUUID() + "\"}",
                Instant.parse("2026-11-07T10:00:00Z"));
    }

    AuditEvent audit(Scope scope) {
        return new AuditEvent(UUID.randomUUID(), scope, "sub-ref-a", "scan.accept", "scan",
                UUID.randomUUID().toString(), "1", AuditOutcome.SUCCEEDED, Instant.parse("2026-11-07T10:00:00Z"),
                "0af7651916cd43dd8448eb211c80319c");
    }

    long outboxCount(TenantId tenant) {
        return DB.admin().sql("select count(*) from comply.outbox_event where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single();
    }

    @Test
    @Tag("REL-02")
    @Tag("DATA-19")
    void REL02_DATA19_enqueueIsIdempotentOnTheStableEventId() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);
        UUID id = UUID.randomUUID();

        boolean first = TenantContext.callAs(alice, () -> scoped.inCurrentTenant(() -> writer.enqueue(event(a, id))));
        boolean second = TenantContext.callAs(alice, () -> scoped.inCurrentTenant(() -> writer.enqueue(event(a, id))));

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(outboxCount(a)).isEqualTo(1);
    }

    @Test
    @Tag("DATA-19")
    void DATA19_databaseAlsoBoundsOutboxPayloads() {
        assertThatThrownBy(() -> DB.admin().sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
                values (:t, gen_random_uuid(), 'scan.requested', 1, jsonb_build_object('blob', repeat('a', 2100)), now())""")
                .param("t", a.value()).update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("outbox_event_payload_check");
    }

    @Test
    @Tag("SEC-03")
    @Tag("SEC-08")
    void SEC03_SEC08_writersRejectAnotherTenantsRecordsBeforeTheDatabase() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);
        JdbcAuditLog auditLog = new JdbcAuditLog(jdbc);

        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> scoped.inCurrentTenant(
                () -> writer.enqueue(event(b, UUID.randomUUID()))))).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            auditLog.append(audit(Scope.tenant(b)));
            return null;
        }))).isInstanceOf(CrossTenantAccessException.class);
        assertThat(outboxCount(b)).isZero();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_adaptersFailClosedWithoutTenantContextOrTenantTransaction() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);

        assertThatThrownBy(() -> scoped.inCurrentTenant(() -> 1)).isInstanceOf(TenantContextMissingException.class);
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> writer.enqueue(event(a, UUID.randomUUID()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
    }

    @Test
    @Tag("OBS-25")
    @Tag("DATA-20")
    void OBS25_DATA20_tenantAuditEventsAreAppendedOnceAndRoutedByScope() {
        JdbcAuditLog auditLog = new JdbcAuditLog(jdbc);
        AuditEvent event = audit(Scope.tenant(a));

        TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            auditLog.append(event);
            auditLog.append(event);
            return null;
        }));

        assertThat(DB.admin().sql("select count(*) from comply.tenant_audit_event where audit_id = :id")
                .param("id", event.auditId()).query(Long.class).single()).isEqualTo(1);
        assertThat(DB.admin().sql("select count(*) from comply.catalog_audit_event where audit_id = :id")
                .param("id", event.auditId()).query(Long.class).single()).isZero();
    }

    @Test
    @Tag("INV-06")
    @Tag("SEC-07")
    @Tag("OBS-25")
    void INV06_SEC07_OBS25_sharedCatalogEventsAreWrittenByCatalogRolesOnly() {
        JdbcAuditLog ingestionLog = new JdbcAuditLog(JdbcClient.create(DB.loginAs("ingestion_rw").dataSource()));
        JdbcAuditLog apiLog = new JdbcAuditLog(jdbc);
        AuditEvent shared = audit(Scope.sharedCatalog());

        ingestionLog.append(shared);

        assertThat(DB.admin().sql("select count(*) from comply.catalog_audit_event where audit_id = :id")
                .param("id", shared.auditId()).query(Long.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> apiLog.append(audit(Scope.sharedCatalog())))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
    }

    @Test
    @Tag("SEC-08")
    @Tag("SEC-03")
    void SEC08_SEC03_tenantDirectoryReturnsOnlyTheCallersTenant() {
        JdbcTenantDirectory directory = new JdbcTenantDirectory(scoped, jdbc);
        AuthenticatedPrincipal bob = new AuthenticatedPrincipal(b, "sub-ref-b", Set.of());

        assertThat(TenantContext.callAs(alice, () -> directory.statusOf(a))).contains(TenantStatus.ACTIVE);
        assertThat(TenantContext.callAs(bob, () -> directory.statusOf(b))).contains(TenantStatus.SUSPENDED);
        assertThatThrownBy(() -> TenantContext.callAs(alice, () -> directory.statusOf(b)))
                .isInstanceOf(CrossTenantAccessException.class);
    }
}
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters -am -Dit.test=JdbcAdaptersIT`
Expected: COMPILATION ERROR. The compiler cannot find the symbols `TenantScopedJdbc`, `JdbcOutboxWriter`, `JdbcAuditLog`, `JdbcTenantDirectory` and `TenantStatus`.

- [ ] **Step 3: Add the core tenant-directory port**

`tenancy/domain/TenantStatus.java`:

```java
package io.github.mjh5153.comply.tenancy.domain;

public enum TenantStatus {
    ACTIVE,
    SUSPENDED,
    DELETION_REQUESTED
}
```

`tenancy/application/port/TenantDirectory.java`:

```java
package io.github.mjh5153.comply.tenancy.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Optional;

/** Looks up only the current tenant; other tenants are rejected, not hidden (SEC-08). */
@Implements({"SEC-08"})
public interface TenantDirectory {
    Optional<TenantStatus> statusOf(TenantId tenantId);
}
```

- [ ] **Step 4: Implement the adapters**

`TenantScopedJdbc.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opens (or joins) a transaction and binds app.tenant_id transaction-locally from TenantContext (SEC-04). */
@Implements({"SEC-04", "SEC-03", "FR-12"})
public final class TenantScopedJdbc {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public TenantScopedJdbc(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public <T> T inCurrentTenant(Supplier<T> work) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return transactions.execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :tenant, true)")
                    .param("tenant", tenant.toString())
                    .query(String.class)
                    .single();
            return work.get();
        });
    }
}
```

`JdbcOutboxWriter.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.application.port.OutboxWriter;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Implements({"REL-02", "DATA-19", "SEC-03", "SEC-08"})
public final class JdbcOutboxWriter implements OutboxWriter {
    private final JdbcClient jdbc;

    public JdbcOutboxWriter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean enqueue(OutboxEvent event) {
        TenantGuard.requireSameTenant(event.tenantId());
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("outbox writes must join the caller's tenant transaction");
        }
        int rows = jdbc.sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
                values (:tenant, :event, :type, :version, cast(:payload as jsonb), :created)
                on conflict (tenant_id, event_id) do nothing""")
                .param("tenant", event.tenantId().value())
                .param("event", event.eventId())
                .param("type", event.eventType())
                .param("version", event.schemaVersion())
                .param("payload", event.payloadJson())
                .param("created", event.createdAt().atOffset(ZoneOffset.UTC))
                .update();
        return rows == 1;
    }
}
```

`JdbcAuditLog.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.application.port.AuditLog;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Routes by explicit Scope: tenant events need the tenant transaction; catalog events need a catalog role. */
@Implements({"OBS-25", "DATA-20", "INV-06", "SEC-07", "SEC-08"})
public final class JdbcAuditLog implements AuditLog {
    private static final String COLUMNS =
            "audit_id, actor_ref, action, target_type, target_ref, target_version, outcome, occurred_at, trace_ref";
    private static final String VALUES =
            ":audit, :actor, :action, :targetType, :targetRef, :targetVersion, :outcome, :occurred, :trace";

    private final JdbcClient jdbc;

    public JdbcAuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(AuditEvent event) {
        JdbcClient.StatementSpec statement;
        if (event.scope() instanceof Scope.Tenant tenant) {
            TenantGuard.requireSameTenant(tenant.tenantId());
            statement = jdbc.sql("insert into comply.tenant_audit_event (tenant_id, " + COLUMNS + ") values (:tenant, "
                            + VALUES + ") on conflict (tenant_id, audit_id) do nothing")
                    .param("tenant", tenant.tenantId().value());
        } else {
            statement = jdbc.sql("insert into comply.catalog_audit_event (" + COLUMNS + ") values (" + VALUES
                    + ") on conflict (audit_id) do nothing");
        }
        statement.param("audit", event.auditId())
                .param("actor", event.actorRef())
                .param("action", event.action())
                .param("targetType", event.targetType())
                .param("targetRef", event.targetRef())
                .param("targetVersion", event.targetVersion())
                .param("outcome", event.outcome().name())
                .param("occurred", event.occurredAt().atOffset(ZoneOffset.UTC))
                .param("trace", event.traceRef())
                .update();
    }
}
```

`JdbcTenantDirectory.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Service guard + repository predicate + RLS: three layers (SEC-03, SEC-08). */
@Implements({"SEC-03", "SEC-08"})
public final class JdbcTenantDirectory implements TenantDirectory {
    private final TenantScopedJdbc scoped;
    private final JdbcClient jdbc;

    public JdbcTenantDirectory(TenantScopedJdbc scoped, JdbcClient jdbc) {
        this.scoped = scoped;
        this.jdbc = jdbc;
    }

    @Override
    public Optional<TenantStatus> statusOf(TenantId tenantId) {
        TenantGuard.requireSameTenant(tenantId);
        return scoped.inCurrentTenant(() -> jdbc.sql("select status from comply.tenant where tenant_id = :tenant")
                .param("tenant", tenantId.value())
                .query(String.class)
                .optional()
                .map(TenantStatus::valueOf));
    }
}
```

`JdbcAdapters.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.application.port.AuditLog;
import io.github.mjh5153.comply.shared.application.port.OutboxWriter;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** Imported by each runtime's composition root; binds core ports to their JDBC implementations (ARCH-02). */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02"})
public class JdbcAdapters {

    @Bean
    TenantScopedJdbc tenantScopedJdbc(JdbcClient jdbcClient, PlatformTransactionManager transactionManager) {
        return new TenantScopedJdbc(jdbcClient, transactionManager);
    }

    @Bean
    OutboxWriter outboxWriter(JdbcClient jdbcClient) {
        return new JdbcOutboxWriter(jdbcClient);
    }

    @Bean
    AuditLog auditLog(JdbcClient jdbcClient) {
        return new JdbcAuditLog(jdbcClient);
    }

    @Bean
    TenantDirectory tenantDirectory(TenantScopedJdbc scoped, JdbcClient jdbcClient) {
        return new JdbcTenantDirectory(scoped, jdbcClient);
    }
}
```

Spring Boot's `JdbcClientAutoConfiguration` and `DataSourceTransactionManagerAutoConfiguration` provide the `JdbcClient` and `PlatformTransactionManager` beans consumed here.

- [ ] **Step 5: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters -am -Dit.test=JdbcAdaptersIT`
Expected: PASS (7 tests).

- [ ] **Step 6: Prove the service guard matters (non-destructive)**

Temporarily comment out `TenantGuard.requireSameTenant(event.tenantId());` in `JdbcOutboxWriter`.
Run the same command.
Expected: `SEC03_SEC08_writersRejectAnotherTenantsRecordsBeforeTheDatabase` FAILS. RLS still blocks the write, but the error is now a `DataAccessException` mentioning `row-level security` instead of `CrossTenantAccessException`. This shows that the two layers are independent.
Restore the line and re-run. Expected: PASS.

- [ ] **Step 7: Run the full build and commit (only when the human authorizes)**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `ARCH02_portsAreInterfacesAndAdaptersNeverReachIntoRuntimes` now checks real adapters.

```bash
git add platform/comply-core/src platform/comply-adapters/src
git commit -m "Add tenant-scoped JDBC adapters for outbox, audit and tenant directory"
```

---

## Task 11: Data purpose register and lifecycle checks

**Files:**
- Create: `platform/data-dictionary/purpose-register.yaml`
- Modify: `platform/comply-adapters/pom.xml` (add `org.yaml:snakeyaml`, test scope; its version is managed by Boot)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java`

**Interfaces:**
- Consumes: the migrated schema (Task 9), `DispositionPolicyId` (Task 8) and `CorrelationKey` (Task 6).
- Produces: `purpose-register.yaml`, with these top-level keys:
  - `version`
  - `nonCollection[]`
  - `logAttributes[]` (Task 13 enforces this list against real log output)
  - `indexes[]`
  - `derivedCopies[]`
  - `classes[]`
- Each class carries exactly these keys: `name`, `table`, `consumers`, `owner`, `systemOfRecord`, `classification`, `scope`, `sensitivity`, `timeSemantics`, `lineage`, `dispositionPolicyId`, `columns`.
- Each column carries exactly these keys: `purpose`, `missing`, `unknown`, `notApplicable`, `stale`.

- [ ] **Step 1: Add the YAML parser for tests**

Add this to `platform/comply-adapters/pom.xml` `<dependencies>`:

```xml
        <dependency>
            <groupId>org.yaml</groupId>
            <artifactId>snakeyaml</artifactId>
            <scope>test</scope>
        </dependency>
```

- [ ] **Step 2: Write the failing tests**

`PurposeRegisterIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.CorrelationKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

@SuppressWarnings("unchecked")
class PurposeRegisterIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    /** Failsafe runs with the module directory as working directory. */
    static final Path REGISTER = Path.of("..", "data-dictionary", "purpose-register.yaml");
    static final Set<String> CLASS_KEYS = Set.of("name", "table", "consumers", "owner", "systemOfRecord",
            "classification", "scope", "sensitivity", "timeSemantics", "lineage", "dispositionPolicyId", "columns");
    static final Set<String> COLUMN_KEYS = Set.of("purpose", "missing", "unknown", "notApplicable", "stale");

    static String text;
    static Map<String, Object> register;

    @BeforeAll
    static void load() throws Exception {
        text = Files.readString(REGISTER);
        register = new Yaml().load(text);
    }

    static List<Map<String, Object>> classes() {
        return (List<Map<String, Object>>) register.get("classes");
    }

    static Set<String> databaseColumns() {
        return new TreeSet<>(DB.admin().sql("""
                select table_name || '.' || column_name from information_schema.columns
                where table_schema = 'comply' and table_name <> 'flyway_schema_history'""")
                .query(String.class).list());
    }

    @Test
    @Tag("DATA-01")
    @Tag("DATA-02")
    @Tag("DATA-03")
    void DATA01_DATA02_DATA03_everyMigratedColumnHasARegisteredPurposeAndEveryClassHasAConsumer() {
        Set<String> registered = new TreeSet<>();
        for (Map<String, Object> c : classes()) {
            assertThat(c.keySet()).as((String) c.get("name")).containsExactlyInAnyOrderElementsOf(CLASS_KEYS);
            assertThat((List<String>) c.get("consumers")).as("consumers of " + c.get("name")).isNotEmpty();
            String table = ((String) c.get("table")).replace("comply.", "");
            ((Map<String, Map<String, String>>) c.get("columns")).forEach((column, meta) -> {
                assertThat(meta.keySet()).as(table + "." + column).containsExactlyInAnyOrderElementsOf(COLUMN_KEYS);
                assertThat(meta.get("purpose")).as(table + "." + column).isNotBlank();
                registered.add(table + "." + column);
            });
        }
        assertThat(registered).isEqualTo(databaseColumns());
    }

    @Test
    @Tag("DATA-05")
    void DATA05_governanceMetadataLivesInTheRegisterNotOnRows() {
        assertThat(databaseColumns()).noneMatch(c -> c.split("\\.")[1].matches(
                "(?i).*(owner|classification|sensitivity|retention|retain_until|disposition|lineage|purpose|legal_basis).*"));
    }

    @Test
    @Tag("DATA-27")
    void DATA27_classesUseKnownDispositionPolicyIdsAndTheRegisterHoldsNoDurations() {
        Set<String> known = Arrays.stream(DispositionPolicyId.values()).map(DispositionPolicyId::id)
                .collect(Collectors.toSet());

        assertThat(classes()).allSatisfy(c -> assertThat(known).contains((String) c.get("dispositionPolicyId")));
        assertThat(text).doesNotContainPattern("(?i)\\b\\d+\\s*(days?|weeks?|months?|years?)\\b")
                .doesNotContainPattern("\\bP\\d+[DWMY]\\b");
    }

    @Test
    @Tag("DATA-30")
    @Tag("DATA-44")
    @Tag("DOM-05")
    @Tag("NG-11")
    void DATA30_DATA44_DOM05_NG11_analystLocationIsDeliberatelyNotCollected() {
        List<Map<String, Object>> decisions = (List<Map<String, Object>>) register.get("nonCollection");
        String locationLike = "(?i).*(location|geo|region|country|ip_addr|client_ip|jurisdiction|latitude|longitude).*";

        assertThat(decisions).anySatisfy(d -> assertThat(d.get("datum")).isEqualTo("analyst_location"));
        assertThat(databaseColumns()).noneMatch(c -> c.split("\\.")[1].matches(locationLike));
        assertThat((List<String>) register.get("logAttributes")).noneMatch(a -> a.matches(locationLike));
    }

    @Test
    @Tag("DATA-41")
    void DATA41_everyIndexBeyondKeysServesARegisteredAccessPath() {
        List<String> extraIndexes = DB.admin().sql("""
                select i.relname from pg_index x
                join pg_class i on i.oid = x.indexrelid
                join pg_namespace n on n.oid = i.relnamespace
                where n.nspname = 'comply'
                  and not exists (select 1 from pg_constraint c where c.conindid = x.indexrelid)""")
                .query(String.class).list();
        List<Map<String, String>> registered = (List<Map<String, String>>) register.get("indexes");

        assertThat(extraIndexes).allSatisfy(ix -> assertThat(registered)
                .anySatisfy(r -> {
                    assertThat(r.get("name")).isEqualTo(ix);
                    assertThat(r.get("accessPath")).isNotBlank();
                }));
    }

    @Test
    @Tag("DATA-24")
    void DATA24_derivedClassesAreNeverSystemsOfRecordAndAreRegisteredAsRebuildable() {
        List<Map<String, Object>> derivedCopies = (List<Map<String, Object>>) register.get("derivedCopies");

        assertThat(classes()).filteredOn(c -> "derived".equals(c.get("classification")))
                .allSatisfy(c -> {
                    assertThat(c.get("systemOfRecord")).isEqualTo(false);
                    assertThat(derivedCopies).anySatisfy(d -> assertThat(d.get("name")).isEqualTo(c.get("name")));
                });
        assertThat(derivedCopies).allSatisfy(d -> assertThat(d.keySet()).contains("name", "rebuildFrom", "purgeBy"));
    }

    @Test
    @Tag("DATA-21")
    @Tag("INV-06")
    void DATA21_INV06_scopeMatchesTenantColumnAndLogAttributesAreReferencesOnly() {
        Set<String> columns = databaseColumns();
        assertThat(classes()).allSatisfy(c -> {
            String table = ((String) c.get("table")).replace("comply.", "");
            boolean hasTenant = columns.contains(table + ".tenant_id");
            assertThat(c.get("scope")).as(table).isEqualTo(hasTenant ? "TENANT" : "SHARED_CATALOG");
            assertThat(c.get("classification")).isIn("source", "asserted", "derived", "operational");
        });
        Set<String> allowed = new TreeSet<>(Set.of("@timestamp", "level", "logger_name", "message", "stack_trace",
                "service", "span_id", "http_method", "http_route", "http_status", "duration_ms", "error_type",
                "event"));
        Arrays.stream(CorrelationKey.values()).map(CorrelationKey::key).forEach(allowed::add);
        assertThat((List<String>) register.get("logAttributes")).isSubsetOf(allowed);
    }
}
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters -am -Dit.test=PurposeRegisterIT`
Expected: FAIL with `NoSuchFileException: ../data-dictionary/purpose-register.yaml` in `@BeforeAll`.

- [ ] **Step 4: Write the register**

`platform/data-dictionary/purpose-register.yaml`:

```yaml
# implements: DATA-01, DATA-02, DATA-03, DATA-05, DATA-21, DATA-24, DATA-27, DATA-30, DATA-41, DATA-44, DOM-05, NG-11
# Purpose register (spec §7). Every persisted column, log attribute, index and derived copy is declared here
# with a named consumer before it may exist. Durations are owner-supplied configuration, never stored here.
version: 1

nonCollection:
  - datum: analyst_location
    covers: [analyst location, inferred region, device location, IP-derived jurisdiction]
    decision: Not collected. Applicability comes only from the operating context and assessment scope the
      tenant asserts; nothing is inferred from where the analyst is.
    requirements: [DATA-30, DATA-44, DOM-05, NG-11]

logAttributes:
  - "@timestamp"
  - level
  - logger_name
  - message
  - stack_trace
  - service
  - event
  - trace_id
  - span_id
  - tenant_ref
  - scan_id
  - source_id
  - retrieval_id
  - artifact_hash
  - catalog_version
  - ruleset_version
  - context_version
  - scope_version
  - parser_version
  - engine_version
  - prompt_version
  - model_id
  - http_method
  - http_route
  - http_status
  - duration_ms
  - error_type

indexes: []

derivedCopies: []

classes:
  - name: tenant
    table: comply.tenant
    consumers: [api request admission (GET /v1/me), tenant deletion orchestration (Phase 4)]
    owner: platform-team
    systemOfRecord: true
    classification: asserted
    scope: TENANT
    sensitivity: internal
    timeSemantics: current state only
    lineage: created by tenant onboarding; tenant_id equals the Identity Platform tenant claim
    dispositionPolicyId: POL-TENANT-RESULT
    columns:
      tenant_id: {purpose: tenant identity and RLS key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      status: {purpose: admit or refuse tenant requests, missing: reject, unknown: reject, notApplicable: reject, stale: re-read per request}

  - name: tenant_audit_event
    table: comply.tenant_audit_event
    consumers: [tenant accountability review, incident investigation]
    owner: platform-team
    systemOfRecord: true
    classification: operational
    scope: TENANT
    sensitivity: confidential
    timeSemantics: occurred_at is event time recorded by the system clock
    lineage: appended by AuditLog for tenant-scoped actions; never updated or deleted
    dispositionPolicyId: POL-AUDIT
    columns:
      tenant_id: {purpose: tenant isolation key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      audit_id: {purpose: idempotent append key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      actor_ref: {purpose: who acted (opaque reference), missing: reject, unknown: system actor reference, notApplicable: reject, stale: not applicable}
      action: {purpose: what was done, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      target_type: {purpose: kind of record acted on, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      target_ref: {purpose: which record was acted on (reference only), missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      target_version: {purpose: version of the record acted on, missing: null, unknown: null, notApplicable: null, stale: not applicable}
      outcome: {purpose: result of the action, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      occurred_at: {purpose: ordering and investigation window, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      trace_ref: {purpose: join to traces and logs, missing: null, unknown: null, notApplicable: null, stale: not applicable}

  - name: catalog_audit_event
    table: comply.catalog_audit_event
    consumers: [catalog provenance review, publication accountability]
    owner: platform-team
    systemOfRecord: true
    classification: operational
    scope: SHARED_CATALOG
    sensitivity: internal
    timeSemantics: occurred_at is event time recorded by the system clock
    lineage: appended by AuditLog for shared-catalog actions; never updated or deleted
    dispositionPolicyId: POL-AUDIT
    columns:
      audit_id: {purpose: idempotent append key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      actor_ref: {purpose: who acted (opaque reference), missing: reject, unknown: system actor reference, notApplicable: reject, stale: not applicable}
      action: {purpose: what was done, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      target_type: {purpose: kind of record acted on, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      target_ref: {purpose: which record was acted on (reference only), missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      target_version: {purpose: version of the record acted on, missing: null, unknown: null, notApplicable: null, stale: not applicable}
      outcome: {purpose: result of the action, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      occurred_at: {purpose: ordering and investigation window, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      trace_ref: {purpose: join to traces and logs, missing: null, unknown: null, notApplicable: null, stale: not applicable}

  - name: outbox_event
    table: comply.outbox_event
    consumers: [outbox relay fast path and drain (Phase 4)]
    owner: platform-team
    systemOfRecord: false
    classification: operational
    scope: TENANT
    sensitivity: internal
    timeSemantics: created_at and published_at are system-recorded times
    lineage: written in the same transaction as the business change; delivery mechanism, not the business record
    dispositionPolicyId: POL-OUTBOX
    columns:
      tenant_id: {purpose: tenant isolation key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      event_id: {purpose: stable idempotency key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      event_type: {purpose: route to the consumer, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      schema_version: {purpose: payload contract version, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      payload: {purpose: references the consumer needs (bounded, no content), missing: reject, unknown: reject, notApplicable: empty object, stale: not applicable}
      created_at: {purpose: drain ordering and lag metric, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      published_at: {purpose: drain bookkeeping, missing: null until published, unknown: null, notApplicable: null, stale: not applicable}
```

- [ ] **Step 5: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters -am -Dit.test=PurposeRegisterIT`
Expected: PASS (7 tests).

- [ ] **Step 6: Prove the column check catches an unregistered field (non-destructive)**

Temporarily delete the `published_at:` line from `purpose-register.yaml`.
Run the same command.
Expected: FAIL in `DATA01_DATA02_DATA03_everyMigratedColumnHasARegisteredPurposeAndEveryClassHasAConsumer`, with `outbox_event.published_at` missing from the expected set.
Restore the line and re-run. Expected: PASS.

- [ ] **Step 7: Run the full build and commit (only when the human authorizes)**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `CodeScanner` picks up the `# implements:` line in the YAML.

```bash
git add platform/data-dictionary platform/comply-adapters
git commit -m "Add data purpose register enforced against the migrated schema"
```

---

## Task 12: `comply-api` composition root — authentication filter, body guard, bounded runtime, `/v1/me`

**Files:**
- Modify: `platform/comply-api/pom.xml`
- Create in `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/`:
  - `ComplyApiApplication.java`
  - `config/RuntimeConfiguration.java`, `config/ProdSafetyConfiguration.java`, `config/ReleaseInfoContributor.java`
  - `security/BearerAuthenticationFilter.java`, `security/DenyAllTenantAuthenticator.java`
  - `web/JsonBodyGuardFilter.java`, `web/Problems.java`, `web/MeController.java`, `dto/MeResponse.java`
- Create: `platform/comply-api/src/main/resources/application.yaml`
- Create: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/security/TestTenantAuthenticator.java`
- Create: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiTestDatabase.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiSecurityIT.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java`

**Interfaces:**
- Consumes:
  - `TenantAuthenticator`, `TenantContext`, `TenantDirectory`, `TenantStatus` (Tasks 7 and 10)
  - `JdbcAdapters` (Task 10), `PostgresTestDatabase` (Task 9, test-jar)
- Produces:
  - HTTP endpoints `GET /v1/me` → `MeResponse(String tenantId, String subjectRef, Set<String> roles, String tenantStatus)`, plus `/actuator/health`, `/actuator/prometheus` and `/actuator/info`
  - Request attribute `comply.tenant_id` (a `TenantId`), set by `BearerAuthenticationFilter` for Task 13's request logging
  - Filter order constants in `RuntimeConfiguration`: `BODY_GUARD_ORDER = Ordered.HIGHEST_PRECEDENCE + 20` and `AUTHENTICATION_ORDER = Ordered.HIGHEST_PRECEDENCE + 30`. Task 13 adds request logging at `+ 10`.
  - `ApiTestDatabase.register(DynamicPropertyRegistry)`, for every API integration test

- [ ] **Step 1: Add the dependencies**

Replace the `<dependencies>` of `platform/comply-api/pom.xml` and add the Boot plugin:

```xml
    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-actuator</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-registry-prometheus</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
            <type>test-jar</type>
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
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
                <executions>
                    <execution>
                        <goals>
                            <goal>build-info</goal>
                            <goal>repackage</goal>
                        </goals>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
```

- [ ] **Step 2: Write the test helpers**

`ApiTestDatabase.java`:

```java
package io.github.mjh5153.comply.runtime.api;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Runtime connects as a non-superuser api_rw member (RLS applies); Flyway uses the migrator (superuser) login. */
final class ApiTestDatabase {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String TENANT_REF_KEY = "test-tenant-ref-key-0123456789abcdef0123456789";

    private ApiTestDatabase() {
    }

    static void register(DynamicPropertyRegistry registry) {
        Login api = DB.loginAs("api_rw");
        Login migrator = DB.superuser();
        registry.add("COMPLY_DB_URL", api::url);
        registry.add("COMPLY_DB_USER", api::username);
        registry.add("COMPLY_DB_PASSWORD", api::password);
        registry.add("COMPLY_MIGRATOR_USER", migrator::username);
        registry.add("COMPLY_MIGRATOR_PASSWORD", migrator::password);
        registry.add("COMPLY_TENANT_REF_KEY", () -> TENANT_REF_KEY);
    }
}
```

`security/TestTenantAuthenticator.java` (in **src/test**, so it never ships):

```java
package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Accepts "test:<tenant-uuid>:<subject-ref>" only under the test profile. */
@Component
@Profile("test")
public class TestTenantAuthenticator implements TenantAuthenticator {

    public static String tokenFor(TenantId tenant, String subjectRef) {
        return "test:" + tenant + ":" + subjectRef;
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        String[] parts = bearerToken.split(":");
        if (parts.length != 3 || !parts[0].equals("test")) {
            return Optional.empty();
        }
        try {
            return Optional.of(new AuthenticatedPrincipal(TenantId.of(parts[1]), parts[2], Set.of("analyst")));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
```

- [ ] **Step 3: Write the failing security tests**

`ApiSecurityIT.java`:

```java
package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ApiTestDatabase.DB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiSecurityIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static HttpEntity<String> request(String token, String json) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(json, headers);
    }

    static TenantId tenant(String status) {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, status);
        return id;
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    @Tag("SEC-08")
    void SEC01_INV07_SEC08_meReturnsOnlyTheAuthenticatedTenant() {
        TenantId a = tenant("ACTIVE");
        tenant("ACTIVE");

        ResponseEntity<Map> response = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(a, "sub-ref-a"), null), Map.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("tenantId", a.toString())
                .containsEntry("tenantStatus", "ACTIVE");
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_anyBodyTenantIdIsRejectedWith400Problem() {
        TenantId a = tenant("ACTIVE");
        String token = TestTenantAuthenticator.tokenFor(a, "sub-ref-a");

        ResponseEntity<String> flat = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"tenantId\":\"" + UUID.randomUUID() + "\"}"), String.class);
        ResponseEntity<String> nested = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"scope\":{\"items\":[{\"tenant_id\":\"x\"}]}}"), String.class);

        assertThat(flat.getStatusCode().value()).isEqualTo(400);
        assertThat(flat.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(flat.getBody()).contains("tenant-in-body");
        assertThat(nested.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @Tag("SEC-04")
    @Tag("SEC-08")
    void SEC04_SEC08_missingInvalidOrUnprovisionedIdentityFailsClosed() {
        ResponseEntity<String> none = http.exchange("/v1/me", HttpMethod.GET, request(null, null), String.class);
        ResponseEntity<String> invalid = http.exchange("/v1/me", HttpMethod.GET, request("forged", null), String.class);
        ResponseEntity<String> unknown = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(new TenantId(UUID.randomUUID()), "s"), null), String.class);
        ResponseEntity<String> suspended = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(tenant("SUSPENDED"), "s"), null), String.class);

        assertThat(none.getStatusCode().value()).isEqualTo(401);
        assertThat(invalid.getStatusCode().value()).isEqualTo(401);
        assertThat(unknown.getStatusCode().value()).isEqualTo(403);
        assertThat(suspended.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @Tag("ARCH-21")
    @Tag("NFR-08")
    void ARCH21_NFR08_oversizedBodiesAreRejectedWith413() {
        TenantId a = tenant("ACTIVE");
        String big = "{\"note\":\"" + "x".repeat(70_000) + "\"}";

        ResponseEntity<String> response = http.exchange("/v1/me", HttpMethod.POST,
                request(TestTenantAuthenticator.tokenFor(a, "s"), big), String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
    }

    @Test
    @Tag("SEC-01")
    void SEC01_prodProfileRefusesToStartWhenTheTestAuthenticatorIsOnTheClasspath() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(ComplyApiApplication.class)
                .profiles("prod")
                .properties("server.port=0")
                .run().close())
                .hasStackTraceContaining("TestTenantAuthenticator is on the classpath");
    }
}
```

`ApiRuntimeIT.java`:

```java
package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiRuntimeIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    Environment env;

    @Test
    @Tag("TF-07")
    void TF07_healthAndPrometheusEndpointsAreExposed() {
        ResponseEntity<String> health = http.getForEntity("/actuator/health", String.class);
        ResponseEntity<String> metrics = http.getForEntity("/actuator/prometheus", String.class);

        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"UP\"");
        assertThat(metrics.getStatusCode().value()).isEqualTo(200);
        assertThat(metrics.getBody()).contains("hikaricp_connections_max");
    }

    @Test
    @Tag("ARCH-22")
    @Tag("TF-07")
    @SuppressWarnings("unchecked")
    void ARCH22_TF07_infoBindsBuildAndSchemaVersionsAndMigrationsUseSeparateCredentials() {
        Map<String, Object> info = http.getForObject("/actuator/info", Map.class);

        assertThat((Map<String, Object>) info.get("comply")).containsEntry("schemaVersion", "4");
        assertThat(info).containsKey("build");
        assertThat(env.getProperty("spring.flyway.user")).isNotEqualTo(env.getProperty("spring.datasource.username"));
    }

    @Test
    @Tag("NFR-08")
    @Tag("ARCH-21")
    void NFR08_ARCH21_runtimeBoundsArePinnedInConfiguration() {
        assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(5);
        assertThat(env.getProperty("server.tomcat.threads.max", Integer.class)).isEqualTo(20);
        assertThat(env.getProperty("server.tomcat.max-connections", Integer.class)).isEqualTo(200);
        assertThat(env.getProperty("comply.http.max-body-bytes", Integer.class)).isEqualTo(65536);
        assertThat(env.getProperty("spring.datasource.hikari.connection-timeout", Integer.class)).isEqualTo(3000);
    }
}
```

- [ ] **Step 4: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-api -am -Dit.test='Api*IT'`
Expected: COMPILATION ERROR. The compiler cannot find `ComplyApiApplication`.

- [ ] **Step 5: Write the configuration**

`platform/comply-api/src/main/resources/application.yaml`:

```yaml
# implements: ARCH-21, NFR-08, TF-08, OBS-15, TF-05, TF-07, ARCH-22
spring:
  application:
    name: comply-api
  main:
    banner-mode: off
  threads:
    virtual:
      enabled: false
  datasource:
    url: ${COMPLY_DB_URL}
    username: ${COMPLY_DB_USER}
    password: ${COMPLY_DB_PASSWORD}
    hikari:
      # REL-09 connection budget: max instances x maximum-pool-size is checked in InfraPolicyTest.
      maximum-pool-size: 5
      minimum-idle: 1
      connection-timeout: 3000
      validation-timeout: 1000
      max-lifetime: 1800000
  flyway:
    enabled: true
    schemas: comply
    user: ${COMPLY_MIGRATOR_USER}
    password: ${COMPLY_MIGRATOR_PASSWORD}
  jackson:
    deserialization:
      fail-on-unknown-properties: true

server:
  shutdown: graceful
  max-http-request-header-size: 16KB
  tomcat:
    threads:
      max: 20
      min-spare: 2
    max-connections: 200
    accept-count: 50
    max-swallow-size: 64KB
    max-http-form-post-size: 64KB
    connection-timeout: 5s

comply:
  http:
    max-body-bytes: 65536
  tenant-ref-key: ${COMPLY_TENANT_REF_KEY}

management:
  endpoints:
    web:
      exposure:
        include: health,prometheus,info
  endpoint:
    health:
      probes:
        enabled: true
  info:
    build:
      enabled: true
```

- [ ] **Step 6: Write the application, the filters and the controller**

`ComplyApiApplication.java`:

```java
package io.github.mjh5153.comply.runtime.api;

import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import(JdbcAdapters.class)
public class ComplyApiApplication {
    public static void main(String[] args) {
        SpringApplication.run(ComplyApiApplication.class, args);
    }
}
```

`config/RuntimeConfiguration.java`:

```java
package io.github.mjh5153.comply.runtime.api.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.security.BearerAuthenticationFilter;
import io.github.mjh5153.comply.runtime.api.security.DenyAllTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.web.JsonBodyGuardFilter;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
@Implements({"SEC-01", "INV-07", "ARCH-21", "NFR-08"})
public class RuntimeConfiguration {
    public static final int REQUEST_LOGGING_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;
    public static final int BODY_GUARD_ORDER = Ordered.HIGHEST_PRECEDENCE + 20;
    public static final int AUTHENTICATION_ORDER = Ordered.HIGHEST_PRECEDENCE + 30;

    /** Fail-closed default until the Identity Platform adapter lands (DEC-IDP, Phase 4). */
    @Bean
    @Profile("!test")
    TenantAuthenticator denyAllTenantAuthenticator() {
        return new DenyAllTenantAuthenticator();
    }

    @Bean
    FilterRegistrationBean<JsonBodyGuardFilter> jsonBodyGuardFilter(
            ObjectMapper objectMapper, @Value("${comply.http.max-body-bytes}") int maxBodyBytes) {
        FilterRegistrationBean<JsonBodyGuardFilter> registration =
                new FilterRegistrationBean<>(new JsonBodyGuardFilter(objectMapper, maxBodyBytes));
        registration.addUrlPatterns("/v1/*");
        registration.setOrder(BODY_GUARD_ORDER);
        return registration;
    }

    @Bean
    FilterRegistrationBean<BearerAuthenticationFilter> bearerAuthenticationFilter(
            TenantAuthenticator authenticator, ObjectMapper objectMapper) {
        FilterRegistrationBean<BearerAuthenticationFilter> registration =
                new FilterRegistrationBean<>(new BearerAuthenticationFilter(authenticator, objectMapper));
        registration.addUrlPatterns("/v1/*");
        registration.setOrder(AUTHENTICATION_ORDER);
        return registration;
    }
}
```

The filter constructors receive `@Value` parameters, not fields, so `ARCH05_ARCH24` (no field injection) still holds.

`config/ProdSafetyConfiguration.java`:

```java
package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.util.ClassUtils;

/** Refuses to start in prod if the test authenticator could be wired (SEC-01). Runs before any bean is created. */
@Configuration(proxyBeanMethods = false)
@Profile("prod")
@Implements({"SEC-01"})
public class ProdSafetyConfiguration {
    static final String TEST_AUTHENTICATOR = "io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator";

    @Bean
    static BeanFactoryPostProcessor refuseTestAuthenticator() {
        return beanFactory -> {
            if (ClassUtils.isPresent(TEST_AUTHENTICATOR, beanFactory.getBeanClassLoader())) {
                throw new IllegalStateException(
                        "prod profile refuses to start: TestTenantAuthenticator is on the classpath");
            }
        };
    }
}
```

`config/ReleaseInfoContributor.java`:

```java
package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

/** Binds the running image to its applied schema version (TF-05). Parser/rule/prompt versions join in later phases. */
@Component
@Implements({"TF-05"})
public class ReleaseInfoContributor implements InfoContributor {
    private final Flyway flyway;

    public ReleaseInfoContributor(Flyway flyway) {
        this.flyway = flyway;
    }

    @Override
    public void contribute(Info.Builder builder) {
        var current = flyway.info().current();
        builder.withDetail("comply", Map.of("schemaVersion", current == null ? "none" : current.getVersion().getVersion()));
    }
}
```

`security/DenyAllTenantAuthenticator.java`:

```java
package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;

@Implements({"SEC-04"})
public final class DenyAllTenantAuthenticator implements TenantAuthenticator {
    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        return Optional.empty();
    }
}
```

`web/Problems.java`:

```java
package io.github.mjh5153.comply.runtime.api.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** RFC 9457 (formerly 7807) problem responses; never echo request content. */
public final class Problems {
    private Problems() {
    }

    public static void write(HttpServletResponse response, ObjectMapper mapper, int status, String type, String title)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "urn:comply:problem:" + type);
        body.put("title", title);
        body.put("status", status);
        response.setStatus(status);
        response.setContentType("application/problem+json");
        mapper.writeValue(response.getOutputStream(), body);
    }
}
```

`web/JsonBodyGuardFilter.java`:

```java
package io.github.mjh5153.comply.runtime.api.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bounds request bodies and rejects any tenant identifier supplied in JSON (SEC-01, INV-07, ARCH-21). */
@Implements({"SEC-01", "INV-07", "ARCH-21", "NFR-08"})
public final class JsonBodyGuardFilter extends OncePerRequestFilter {
    private final ObjectMapper mapper;
    private final int maxBodyBytes;

    public JsonBodyGuardFilter(ObjectMapper mapper, int maxBodyBytes) {
        this.mapper = mapper;
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBodyBytes) {
            Problems.write(response, mapper, 413, "body-too-large", "Request body exceeds the limit");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(maxBodyBytes + 1);
        if (body.length > maxBodyBytes) {
            Problems.write(response, mapper, 413, "body-too-large", "Request body exceeds the limit");
            return;
        }
        if (body.length > 0) {
            JsonNode json;
            try {
                json = mapper.readTree(body);
            } catch (JsonProcessingException e) {
                Problems.write(response, mapper, 400, "malformed-json", "Request body is not valid JSON");
                return;
            }
            if (containsTenantKey(json)) {
                Problems.write(response, mapper, 400, "tenant-in-body",
                        "Tenant is derived from the authenticated identity and must not be sent");
                return;
            }
        }
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    static boolean containsTenantKey(JsonNode node) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String key = field.getKey().replace("_", "").toLowerCase();
                if (key.equals("tenantid") || key.equals("tenant") || containsTenantKey(field.getValue())) {
                    return true;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (containsTenantKey(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("async body reading is not supported");
                }

                @Override
                public int read() {
                    return in.read();
                }
            };
        }
    }
}
```

`security/BearerAuthenticationFilter.java`:

```java
package io.github.mjh5153.comply.runtime.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.web.Problems;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import org.springframework.web.filter.OncePerRequestFilter;

/** Binds TenantContext from the validated identity for the duration of the request (SEC-01, SEC-04, INV-07). */
@Implements({"SEC-01", "SEC-04", "INV-07"})
public final class BearerAuthenticationFilter extends OncePerRequestFilter {
    public static final String TENANT_ATTRIBUTE = "comply.tenant_id";
    private final TenantAuthenticator authenticator;
    private final ObjectMapper mapper;

    public BearerAuthenticationFilter(TenantAuthenticator authenticator, ObjectMapper mapper) {
        this.authenticator = authenticator;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        Optional<AuthenticatedPrincipal> principal = header != null && header.startsWith("Bearer ")
                ? authenticator.authenticate(header.substring(7).strip())
                : Optional.empty();
        if (principal.isEmpty()) {
            response.setHeader("WWW-Authenticate", "Bearer");
            Problems.write(response, mapper, 401, "unauthenticated", "A valid bearer token is required");
            return;
        }
        request.setAttribute(TENANT_ATTRIBUTE, principal.get().tenantId());
        try {
            TenantContext.runAs(principal.get(), () -> {
                try {
                    chain.doFilter(request, response);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } catch (ServletException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }
}
```

`dto/MeResponse.java`:

```java
package io.github.mjh5153.comply.runtime.api.dto;

import java.util.Set;

public record MeResponse(String tenantId, String subjectRef, Set<String> roles, String tenantStatus) {
}
```

`web/MeController.java`:

```java
package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.dto.MeResponse;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Implements({"SEC-08", "INV-07"})
public class MeController {
    private final TenantDirectory tenants;

    public MeController(TenantDirectory tenants) {
        this.tenants = tenants;
    }

    @GetMapping("/v1/me")
    public ResponseEntity<?> me() {
        AuthenticatedPrincipal principal = TenantContext.requireCurrent();
        return tenants.statusOf(principal.tenantId())
                .filter(status -> status == TenantStatus.ACTIVE)
                .<ResponseEntity<?>>map(status -> ResponseEntity.ok(new MeResponse(principal.tenantId().toString(),
                        principal.subjectRef(), principal.roles(), status.name())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Tenant is not active")));
    }
}
```

(`POST /v1/me` has no handler. Bodies with a tenant key or an oversized body are rejected by the filter before routing. A clean POST gets `405`, which no test depends on.)

- [ ] **Step 7: Run the tests and confirm they pass**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-api -am -Dit.test='Api*IT'`
Expected: PASS (8 tests). If `SEC01_prodProfileRefusesToStart…` fails because of datasource binding instead of the guard message, check that `ProdSafetyConfiguration.refuseTestAuthenticator()` is `static`. A static `BeanFactoryPostProcessor` runs before any datasource bean is created.

- [ ] **Step 8: Prove the body guard is what rejects `tenantId` (non-destructive)**

Temporarily make `containsTenantKey` return `false`.
Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-api -am -Dit.test=ApiSecurityIT`
Expected: `SEC01_INV07_anyBodyTenantIdIsRejectedWith400Problem` FAILS with status 405 instead of 400.
Restore the method and re-run. Expected: PASS.

- [ ] **Step 9: Run the full build, confirm the prototype is untouched, and commit (only when the human authorizes)**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1` and then `mvn -B verify` at the repository root.
Expected: both report BUILD SUCCESS. The root build still runs 23 tests with 0 failures.

```bash
git add platform/comply-api
git commit -m "Add comply-api root with identity-derived tenant, body guard and bounded runtime"
```

---

---

## Task 13: Observability — JSON logs on stdout, OpenTelemetry tracing, tenant references, request logging

**Files:**
- Modify: `platform/comply-adapters/pom.xml` (add `net.logstash.logback:logstash-logback-encoder`)
- Modify: `platform/comply-api/pom.xml` (add `io.micrometer:micrometer-tracing-bridge-otel`, test `org.awaitility:awaitility`)
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/observability/TenantRefHasher.java`
- Create: `platform/comply-adapters/src/main/resources/comply/logback-json.xml`
- Create: `platform/comply-api/src/main/resources/logback-spring.xml`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/RequestLoggingFilter.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/ObservabilityConfiguration.java`
- Modify: `platform/comply-api/src/main/resources/application.yaml` (tracing sampling)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/observability/TenantRefHasherTest.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/observability/LoggingConfigurationTest.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ObservabilityIT.java`

**Interfaces:**
- Consumes:
  - `TenantId`, `CorrelationKey` (Task 6)
  - `BearerAuthenticationFilter.TENANT_ATTRIBUTE`, `RuntimeConfiguration.REQUEST_LOGGING_ORDER`, `ApiTestDatabase` (Task 12)
  - `purpose-register.yaml` `logAttributes` (Task 11)
- Produces:
  - `TenantRefHasher(byte[] key)`. The key must be at least 32 bytes.
    - `static TenantRefHasher fromConfiguredKey(String key)`
    - `String refFor(TenantId tenantId)`, returning `tr_` followed by 32 lowercase hex characters
  - Classpath resource `comply/logback-json.xml`, an `<included>` fragment. Every runtime's `logback-spring.xml` includes it after declaring the `serviceName` property (Task 14 reuses it).
  - Log line `event=http_request_completed`, with these fields: `http_method`, `http_route`, `http_status`, `duration_ms`, `trace_id`, `span_id`, and `tenant_ref` when authenticated.

- [ ] **Step 1: Write the failing unit tests**

`TenantRefHasherTest.java`:

```java
package io.github.mjh5153.comply.adapters.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.shared.domain.TenantId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TenantRefHasherTest {

    static final String KEY_A = "k".repeat(32);
    static final String KEY_B = "q".repeat(32);
    static final TenantId TENANT = TenantId.of("8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10");

    @Test
    @Tag("OBS-03")
    @Tag("FR-12")
    void OBS03_FR12_tenantRefIsAStableKeyedHashAndShortKeysAreRejected() {
        TenantRefHasher a = TenantRefHasher.fromConfiguredKey(KEY_A);

        assertThat(a.refFor(TENANT)).matches("tr_[0-9a-f]{32}")
                .isEqualTo(a.refFor(TENANT))
                .isNotEqualTo(TenantRefHasher.fromConfiguredKey(KEY_B).refFor(TENANT))
                .doesNotContain(TENANT.toString().replace("-", "").substring(0, 8));
        assertThatThrownBy(() -> TenantRefHasher.fromConfiguredKey("short"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at least 32 bytes");
        assertThatThrownBy(() -> TenantRefHasher.fromConfiguredKey(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
```

`LoggingConfigurationTest.java`:

```java
package io.github.mjh5153.comply.runtime.api.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class LoggingConfigurationTest {

    static String resource(String name) throws Exception {
        try (InputStream in = LoggingConfigurationTest.class.getClassLoader().getResourceAsStream(name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @Tag("TF-11")
    void TF11_loggingWritesOnlyToAConsoleAppenderAndNeverToLocalFiles() throws Exception {
        String fragment = resource("comply/logback-json.xml");
        String runtime = resource("logback-spring.xml");
        String application = resource("application.yaml");

        assertThat(fragment).contains("ch.qos.logback.core.ConsoleAppender", "net.logstash.logback.encoder.LogstashEncoder")
                .doesNotContain("FileAppender", "<file>", "System.err");
        assertThat(runtime).contains("<include resource=\"comply/logback-json.xml\"/>").doesNotContain("<appender");
        assertThat(application).doesNotContainPattern("(?m)^\\s*file:").doesNotContain("logging.file");
    }
}
```

- [ ] **Step 2: Write the failing integration test**

`ObservabilityIT.java`:

```java
package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ApiTestDatabase.DB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.adapters.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.tracing.Tracer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityIT {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    TenantRefHasher hasher;

    @Autowired
    Tracer tracer;

    static TenantId activeTenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    /** Parses every non-blank stdout line written since {@code from}; a non-JSON line fails the test. */
    static List<JsonNode> jsonLinesSince(CapturedOutput output, int from) throws Exception {
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        return lines;
    }

    /** Waits for a request log line; {@code route == null} matches any route. */
    static JsonNode awaitRequestLog(CapturedOutput output, int from, String method, String route) {
        JsonNode[] found = new JsonNode[1];
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            for (JsonNode line : jsonLinesSince(output, from)) {
                if ("http_request_completed".equals(line.path("event").asText())
                        && method.equals(line.path("http_method").asText())
                        && (route == null || route.equals(line.path("http_route").asText()))) {
                    found[0] = line;
                    return true;
                }
            }
            return false;
        });
        return found[0];
    }

    @Test
    @Tag("OBS-01")
    @Tag("TF-11")
    void OBS01_TF11_everyLogLineIsJsonOnStdoutAndTracingIsOpenTelemetry(CapturedOutput output) throws Exception {
        int from = output.getOut().length();
        int errFrom = output.getErr().length();
        TenantId tenant = activeTenant();

        http.exchange("/v1/me", HttpMethod.GET,
                new HttpEntity<>(headers(TestTenantAuthenticator.tokenFor(tenant, "s"))), String.class);
        http.exchange("/v1/me", HttpMethod.GET, new HttpEntity<>(headers(null)), String.class);
        awaitRequestLog(output, from, "GET", "/v1/me");
        awaitRequestLog(output, from, "GET", "unmatched");

        assertThat(jsonLinesSince(output, from)).isNotEmpty()
                .allSatisfy(line -> assertThat(line.has("@timestamp") && line.has("level")).isTrue());
        assertThat(output.getErr().substring(errFrom)).isBlank();
        assertThat(tracer.getClass().getName()).isEqualTo("io.micrometer.tracing.otel.bridge.OtelTracer");
    }

    @Test
    @Tag("DATA-21")
    @Tag("DATA-32")
    @Tag("OBS-03")
    @SuppressWarnings("unchecked")
    void DATA21_DATA32_OBS03_logsUseOnlyAllowListedKeysAndCarryNoContentOrRawIdentifiers(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();
        TenantId tenant = activeTenant();
        String token = TestTenantAuthenticator.tokenFor(tenant, "subject-marker-55d1");

        http.exchange("/v1/me?probe=QUERY-MARKER-7f3a", HttpMethod.GET, new HttpEntity<>(headers(token)), String.class);
        http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>("{\"note\":\"BODY-MARKER-91c2\"}", headers(token)), String.class);
        awaitRequestLog(output, from, "GET", "/v1/me");
        awaitRequestLog(output, from, "POST", null); // 405: the route may be unresolved, any POST line counts

        Map<String, Object> register = new Yaml().load(
                Files.readString(Path.of("..", "data-dictionary", "purpose-register.yaml")));
        Set<String> allowed = Set.copyOf((List<String>) register.get("logAttributes"));
        for (JsonNode line : jsonLinesSince(output, from)) {
            Iterator<String> keys = line.fieldNames();
            while (keys.hasNext()) {
                assertThat(allowed).as("log attribute in %s", line).contains(keys.next());
            }
        }
        assertThat(output.getOut().substring(from)).doesNotContain(
                tenant.toString(), token, "subject-marker-55d1", "QUERY-MARKER-7f3a", "BODY-MARKER-91c2", "probe=");
    }

    @Test
    @Tag("FR-12")
    @Tag("OBS-02")
    @Tag("GCP-12")
    void FR12_OBS02_GCP12_requestLogsCorrelateTraceAndTenantRefAndMetricsAreRecorded(CapturedOutput output) {
        int from = output.getOut().length();
        TenantId tenant = activeTenant();
        HttpHeaders headers = headers(TestTenantAuthenticator.tokenFor(tenant, "s"));
        headers.set("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01");

        http.exchange("/v1/me", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        JsonNode log = awaitRequestLog(output, from, "GET", "/v1/me");
        String metrics = http.getForObject("/actuator/prometheus", String.class);

        assertThat(log.path("trace_id").asText()).isEqualTo(TRACE_ID);
        assertThat(log.path("span_id").asText()).matches("[0-9a-f]{16}");
        assertThat(log.path("tenant_ref").asText()).isEqualTo(hasher.refFor(tenant)).matches("tr_[0-9a-f]{32}");
        assertThat(log.path("http_status").asInt()).isEqualTo(200);
        assertThat(log.path("duration_ms").isIntegralNumber()).isTrue();
        assertThat(metrics).contains("http_server_requests_seconds_count").contains("uri=\"/v1/me\"");
    }
}
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-adapters,comply-api -am -Dtest='TenantRefHasherTest,LoggingConfigurationTest' -Dit.test=ObservabilityIT -Dsurefire.failIfNoSpecifiedTests=false`
Expected: COMPILATION ERROR. The compiler cannot find `TenantRefHasher`.

- [ ] **Step 4: Add the dependencies**

In `platform/comply-adapters/pom.xml` `<dependencies>`, the version is managed in the parent:

```xml
        <dependency>
            <groupId>net.logstash.logback</groupId>
            <artifactId>logstash-logback-encoder</artifactId>
        </dependency>
```

In `platform/comply-api/pom.xml` `<dependencies>`, the version is managed by Boot:

```xml
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-tracing-bridge-otel</artifactId>
        </dependency>
        <dependency>
            <groupId>org.awaitility</groupId>
            <artifactId>awaitility</artifactId>
            <scope>test</scope>
        </dependency>
```

- [ ] **Step 5: Implement the tenant reference hasher**

`TenantRefHasher.java`:

```java
package io.github.mjh5153.comply.adapters.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Opaque, keyed tenant reference for logs and metrics; the raw tenantId never leaves the request (OBS-03, FR-12). */
@Implements({"OBS-02", "OBS-03", "FR-12"})
public final class TenantRefHasher {
    private static final int MIN_KEY_BYTES = 32;
    private final SecretKeySpec key;

    public TenantRefHasher(byte[] key) {
        if (key == null || key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("tenant-ref key must be at least 32 bytes");
        }
        this.key = new SecretKeySpec(key.clone(), "HmacSHA256");
    }

    public static TenantRefHasher fromConfiguredKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("tenant-ref key must be at least 32 bytes");
        }
        return new TenantRefHasher(key.getBytes(StandardCharsets.UTF_8));
    }

    public String refFor(TenantId tenantId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] digest = mac.doFinal(tenantId.toString().getBytes(StandardCharsets.UTF_8));
            return "tr_" + HexFormat.of().formatHex(digest, 0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
```

- [ ] **Step 6: Write the logging configuration**

`platform/comply-adapters/src/main/resources/comply/logback-json.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!-- implements: OBS-01, OBS-02, TF-11, DATA-21 -->
<!-- One JSON object per line on stdout. MDC is allow-listed (traceId/spanId only) and renamed to snake_case. -->
<included>
    <appender name="JSON_STDOUT" class="ch.qos.logback.core.ConsoleAppender">
        <encoder class="net.logstash.logback.encoder.LogstashEncoder">
            <customFields>{"service":"${serviceName}"}</customFields>
            <fieldNames>
                <version>[ignore]</version>
                <levelValue>[ignore]</levelValue>
                <thread>[ignore]</thread>
            </fieldNames>
            <includeMdcKeyName>traceId</includeMdcKeyName>
            <includeMdcKeyName>spanId</includeMdcKeyName>
            <mdcKeyFieldName>traceId=trace_id</mdcKeyFieldName>
            <mdcKeyFieldName>spanId=span_id</mdcKeyFieldName>
        </encoder>
    </appender>
    <root level="INFO">
        <appender-ref ref="JSON_STDOUT"/>
    </root>
</included>
```

`platform/comply-api/src/main/resources/logback-spring.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!-- implements: OBS-01, TF-11 -->
<configuration>
    <springProperty scope="context" name="serviceName" source="spring.application.name"/>
    <include resource="comply/logback-json.xml"/>
</configuration>
```

Append this to the `management:` block of `platform/comply-api/src/main/resources/application.yaml`:

```yaml
  tracing:
    sampling:
      probability: 1.0
```

(Phase 5 tunes sampling and adds the Cloud Trace exporter. Phase 1 proves in-process correlation only.)

- [ ] **Step 7: Implement request logging**

`observability/RequestLoggingFilter.java`:

```java
package io.github.mjh5153.comply.runtime.api.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.security.BearerAuthenticationFilter;
import io.github.mjh5153.comply.shared.domain.TenantId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/** One structured line per request: route template (never the raw path or query), status, duration, tenant_ref. */
@Implements({"OBS-01", "OBS-02", "OBS-03", "FR-12", "GCP-12", "DATA-21", "DATA-32"})
public final class RequestLoggingFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(RequestLoggingFilter.class);
    private final TenantRefHasher hasher;

    public RequestLoggingFilter(TenantRefHasher hasher) {
        this.hasher = hasher;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            List<Object> fields = new ArrayList<>(List.of(
                    kv("event", "http_request_completed"),
                    kv("http_method", request.getMethod()),
                    kv("http_route", pattern == null ? "unmatched" : pattern.toString()),
                    kv("http_status", response.getStatus()),
                    kv("duration_ms", (System.nanoTime() - start) / 1_000_000)));
            if (request.getAttribute(BearerAuthenticationFilter.TENANT_ATTRIBUTE) instanceof TenantId tenant) {
                fields.add(kv("tenant_ref", hasher.refFor(tenant)));
            }
            LOG.info("http request completed", fields.toArray());
        }
    }
}
```

`observability/ObservabilityConfiguration.java`:

```java
package io.github.mjh5153.comply.runtime.api.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.config.RuntimeConfiguration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@Implements({"OBS-03", "FR-12"})
public class ObservabilityConfiguration {

    @Bean
    TenantRefHasher tenantRefHasher(@Value("${comply.tenant-ref-key}") String key) {
        return TenantRefHasher.fromConfiguredKey(key);
    }

    @Bean
    FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilter(TenantRefHasher hasher) {
        FilterRegistrationBean<RequestLoggingFilter> registration =
                new FilterRegistrationBean<>(new RequestLoggingFilter(hasher));
        registration.setOrder(RuntimeConfiguration.REQUEST_LOGGING_ORDER);
        return registration;
    }
}
```

The filter order is the Boot observation filter (`HIGHEST_PRECEDENCE + 1`), then request logging (`+10`), then the body guard (`+20`), then authentication (`+30`). The trace scope is therefore open while the log line is written. The tenant attribute is read after the chain returns, so it is present for authenticated requests.

- [ ] **Step 8: Run the tests and confirm they pass**

Run the Step 3 command.
Expected: PASS (1 + 1 unit tests, 3 integration tests). If `DATA21_DATA32_OBS03…` fails on an unexpected key, do not add it to the allow-list without a named consumer (DATA-21). Most likely the encoder emitted an extra default field. Suppress it in `logback-json.xml` with `[ignore]`.

- [ ] **Step 9: Prove the content check detects a leak (non-destructive)**

Temporarily add `kv("http_query", request.getQueryString())` to the `fields` list in `RequestLoggingFilter`.
Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-api -am -Dit.test=ObservabilityIT`
Expected: `DATA21_DATA32_OBS03_logsUseOnlyAllowListedKeysAndCarryNoContentOrRawIdentifiers` FAILS. It reports both the `http_query` key and the `QUERY-MARKER-7f3a` content.
Remove the line and re-run. Expected: PASS.

- [ ] **Step 10: Run the full build and commit (only when the human authorizes)**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS.

```bash
git add platform/comply-adapters platform/comply-api
git commit -m "Add JSON stdout logging, OpenTelemetry tracing and keyed tenant references"
```

---

## Task 14: `comply-ingestion` and `comply-scan-worker` composition roots

**Files:**
- Modify: `platform/comply-ingestion/pom.xml`, `platform/comply-scan-worker/pom.xml`
- Create: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/ComplyIngestionApplication.java`, `.../runtime/ingestion/IngestionRunner.java`
- Create: `platform/comply-ingestion/src/main/resources/application.yaml`, `logback-spring.xml`
- Create: `platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/ComplyScanWorkerApplication.java`
- Create: `platform/comply-scan-worker/src/main/resources/application.yaml`, `logback-spring.xml`
- Test: `platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/IngestionJobIT.java`
- Test: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/ScanWorkerIT.java`

**Interfaces:**
- Consumes:
  - `JdbcAdapters` (Task 10)
  - `PostgresTestDatabase` (Task 9, test-jar)
  - `comply/logback-json.xml` (Task 13)
- Produces:
  - Two runtimes that later phases fill in:
    - `comply-ingestion`: a non-web Cloud Run job that exits 0, with a Hikari pool of 2.
    - `comply-scan-worker`: a web runtime with health and metrics, a Hikari pool of 5 and 8 Tomcat threads.
  - REL-09 pool sizes, which Task 16 reads from these `application.yaml` files.
  - Log event `ingestion_run_completed`.

- [ ] **Step 1: Replace the dependencies in both POMs**

`platform/comply-ingestion/pom.xml`: replace `<dependencies>` and add `<build>`:

```xml
    <!-- implements: ARCH-03 -->
    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
            <type>test-jar</type>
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
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
                <executions>
                    <execution>
                        <goals>
                            <goal>build-info</goal>
                            <goal>repackage</goal>
                        </goals>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
```

`platform/comply-scan-worker/pom.xml`: replace `<dependencies>` and add the same `<build>` block:

```xml
    <!-- implements: ARCH-03 -->
    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-actuator</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-registry-prometheus</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-tracing-bridge-otel</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-adapters</artifactId>
            <type>test-jar</type>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.testcontainers</groupId>
            <artifactId>postgresql</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
```

- [ ] **Step 2: Write the failing tests**

`IngestionJobIT.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class IngestionJobIT {

    static List<Path> workingDirectory() throws Exception {
        try (Stream<Path> files = Files.walk(Path.of("").toAbsolutePath(), 1)) {
            return files.sorted().toList();
        }
    }

    @Test
    @Tag("TF-06")
    void TF06_ingestionJobRunsToCompletionWithoutLocalState(CapturedOutput output) throws Exception {
        Login ingestion = PostgresTestDatabase.get().loginAs("ingestion_rw");
        List<Path> before = workingDirectory();

        ConfigurableApplicationContext context = new SpringApplicationBuilder(ComplyIngestionApplication.class)
                .properties("COMPLY_DB_URL=" + ingestion.url(), "COMPLY_DB_USER=" + ingestion.username(),
                        "COMPLY_DB_PASSWORD=" + ingestion.password())
                .run();
        int exitCode = SpringApplication.exit(context);

        assertThat(exitCode).isZero();
        assertThat(context.getEnvironment().getProperty("spring.main.web-application-type")).isEqualTo("none");
        assertThat(output.getOut()).contains("\"event\":\"ingestion_run_completed\"");
        assertThat(workingDirectory()).as("job must not write local files").isEqualTo(before);
    }
}
```

`ScanWorkerIT.java`:

```java
package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ScanWorkerIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        Login worker = PostgresTestDatabase.get().loginAs("worker_rw");
        registry.add("COMPLY_DB_URL", worker::url);
        registry.add("COMPLY_DB_USER", worker::username);
        registry.add("COMPLY_DB_PASSWORD", worker::password);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    Environment env;

    @Test
    @Tag("TF-07")
    void TF07_scanWorkerExposesHealthAndPrometheusWithABoundedPool() {
        ResponseEntity<String> health = http.getForEntity("/actuator/health", String.class);
        ResponseEntity<String> metrics = http.getForEntity("/actuator/prometheus", String.class);

        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"UP\"");
        assertThat(metrics.getBody()).contains("hikaricp_connections_max");
        assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(5);
        assertThat(env.getProperty("spring.flyway.enabled", Boolean.class)).isFalse();
    }
}
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-ingestion,comply-scan-worker -am -Dit.test='IngestionJobIT,ScanWorkerIT'`
Expected: COMPILATION ERROR. The compiler cannot find `ComplyIngestionApplication`, and `@SpringBootTest` finds no `@SpringBootConfiguration` for the worker.

- [ ] **Step 4: Write the ingestion runtime**

`ComplyIngestionApplication.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Cloud Run job: run once, exit with a status code, keep no local state (TF-06). */
@SpringBootApplication
@Import(JdbcAdapters.class)
@Implements({"TF-06", "ARCH-03"})
public class ComplyIngestionApplication {
    public static void main(String[] args) {
        System.exit(SpringApplication.exit(SpringApplication.run(ComplyIngestionApplication.class, args)));
    }
}
```

`IngestionRunner.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Phase 1: proves the job reaches its backing service and completes. Phase 2 replaces the body with the pipeline. */
@Component
@Implements({"TF-06"})
public class IngestionRunner implements CommandLineRunner {
    private static final Logger LOG = LoggerFactory.getLogger(IngestionRunner.class);
    private final JdbcClient jdbc;

    public IngestionRunner(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(String... args) {
        jdbc.sql("select 1").query(Integer.class).single();
        LOG.info("ingestion run completed", kv("event", "ingestion_run_completed"));
    }
}
```

`platform/comply-ingestion/src/main/resources/application.yaml`:

```yaml
# implements: TF-06, TF-08, REL-09
spring:
  application:
    name: comply-ingestion
  main:
    web-application-type: none
    banner-mode: off
  datasource:
    url: ${COMPLY_DB_URL}
    username: ${COMPLY_DB_USER}
    password: ${COMPLY_DB_PASSWORD}
    hikari:
      maximum-pool-size: 2
      minimum-idle: 0
      connection-timeout: 3000
  flyway:
    enabled: false
```

`platform/comply-ingestion/src/main/resources/logback-spring.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!-- implements: OBS-01, TF-11 -->
<configuration>
    <springProperty scope="context" name="serviceName" source="spring.application.name"/>
    <include resource="comply/logback-json.xml"/>
</configuration>
```

- [ ] **Step 5: Write the scan-worker runtime**

`ComplyScanWorkerApplication.java`:

```java
package io.github.mjh5153.comply.runtime.worker;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Push-subscription worker (Phase 4 adds the endpoint). Phase 1: health, metrics, bounded pool (TF-07, REL-09). */
@SpringBootApplication
@Import(JdbcAdapters.class)
@Implements({"TF-06", "TF-07", "ARCH-03"})
public class ComplyScanWorkerApplication {
    public static void main(String[] args) {
        SpringApplication.run(ComplyScanWorkerApplication.class, args);
    }
}
```

`platform/comply-scan-worker/src/main/resources/application.yaml`:

```yaml
# implements: TF-07, TF-08, REL-09, ARCH-21
spring:
  application:
    name: comply-scan-worker
  main:
    banner-mode: off
  datasource:
    url: ${COMPLY_DB_URL}
    username: ${COMPLY_DB_USER}
    password: ${COMPLY_DB_PASSWORD}
    hikari:
      maximum-pool-size: 5
      minimum-idle: 1
      connection-timeout: 3000
  flyway:
    enabled: false

server:
  shutdown: graceful
  tomcat:
    threads:
      max: 8
    max-connections: 50
    accept-count: 20

management:
  endpoints:
    web:
      exposure:
        include: health,prometheus,info
  endpoint:
    health:
      probes:
        enabled: true
  tracing:
    sampling:
      probability: 1.0
```

`platform/comply-scan-worker/src/main/resources/logback-spring.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!-- implements: OBS-01, TF-11 -->
<configuration>
    <springProperty scope="context" name="serviceName" source="spring.application.name"/>
    <include resource="comply/logback-json.xml"/>
</configuration>
```

- [ ] **Step 6: Run the tests and confirm they pass**

Run the Step 3 command.
Expected: PASS (2 tests).

- [ ] **Step 7: Prove the local-state check works (non-destructive)**

Temporarily add `java.nio.file.Files.writeString(java.nio.file.Path.of("ingestion.state"), "x");` at the end of `IngestionRunner.run`. Add `throws Exception` to `run` if needed.
Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-ingestion -am -Dit.test=IngestionJobIT`
Expected: FAIL with `job must not write local files`.
Remove the line, delete `platform/comply-ingestion/ingestion.state`, and re-run. Expected: PASS.

- [ ] **Step 8: Run the full build and commit (only when the human authorizes)**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `ArchitectureTest` confirms that the three runtimes do not depend on one another.

```bash
git add platform/comply-ingestion platform/comply-scan-worker
git commit -m "Add ingestion job and scan worker composition roots"
```

---

## Task 15: Architecture decision records ADR-001 … ADR-011

**Files:**
- Create: `docs/adr/ADR-001-side-by-side-platform-reactor.md`
- Create: `docs/adr/ADR-002-two-module-core-adapters.md`
- Create: `docs/adr/ADR-003-rls-plus-application-tenant-filters.md`
- Create: `docs/adr/ADR-004-gcp-identity-platform.md`
- Create: `docs/adr/ADR-005-custom-predicate-ast-kleene.md`
- Create: `docs/adr/ADR-006-transactional-outbox.md`
- Create: `docs/adr/ADR-007-no-redis-vector-gke-workflow-agent-framework.md`
- Create: `docs/adr/ADR-008-content-addressed-gcs-raw-store.md`
- Create: `docs/adr/ADR-009-deterministic-workflow-bounded-agents.md`
- Create: `docs/adr/ADR-010-twelve-factor-alignment.md`
- Create: `docs/adr/ADR-011-cloud-sql-sizing-connection-budget.md`

**Interfaces:**
- Consumes: the `EvidenceIndex.adrMentions(adr, id)` rule from Task 5. An `A:ADR-nnn` row is verified when a file `docs/adr/ADR-nnn-*.md` exists and contains the ID.
- Produces: the ADRs that Task 16's Terraform and Task 18's evidence cite.

- [ ] **Step 1: Confirm the A rows are open**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`, then `grep -E "^\| (NG-0[6-9]|ARCH-0[379]|DATA-3[35]|ING-23|GCP-13|TF-0[16]|DEC-IDP) " platform/target/traceability/matrix.md`
Expected: every listed row shows state `open`. Their ADR files do not exist yet, so the problems read `ADR-xxx missing or does not cite …`.

- [ ] **Step 2: Verify the external facts that ADR-004 and ADR-011 cite (PROC-06)**

Fetch these official pages and confirm each statement quoted in the ADRs below. Record each URL and the date you fetched it in the ADR's **References** section.
- https://cloud.google.com/sql/docs/postgres/flags. Confirm that `max_connections` is a supported flag and that its default depends on instance memory.
- https://cloud.google.com/sql/docs/postgres/managed-connection-pooling. Confirm that managed connection pooling requires Cloud SQL Enterprise Plus edition.
- https://cloud.google.com/sql/docs/postgres/editions-intro. Confirm that the Enterprise edition is available for PostgreSQL 16.
- https://cloud.google.com/identity-platform/docs/multi-tenancy-authentication. Confirm that ID tokens of multi-tenant Identity Platform projects carry a `firebase.tenant` claim.

If any statement does not match the documentation, STOP and report the difference to the human before writing the ADR (PROC-06, PROC-08).

- [ ] **Step 3: Write the ADRs**

Each ADR uses the same headings. Write them exactly as shown, adding only the fetched-on dates from Step 2.

`docs/adr/ADR-001-side-by-side-platform-reactor.md`:

```markdown
# ADR-001: Side-by-side `platform/` reactor next to the untouched prototype

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: DEC-PROTO, ARCH-25, ARCH-26, PRE-04

## Context
The repository root is a Spring Boot prototype deployed to Render from `pom.xml`, `src/`, `Dockerfile` and `render.yaml`. The human decided that the prototype must not be affected (DEC-PROTO).

## Options
1. Convert the root into a multi-module reactor. This changes the Render build.
2. Create a new repository. This loses the shared history and CI, and contradicts TF-01 (one repository).
3. Add a separate `platform/` reactor with its own wrapper and leave the root untouched.

## Decision
Option 3. `PrototypeIsolationTest` fails the build if any prototype path differs from the branch base. CI keeps the prototype `build` job byte-identical (Task 17).

## Consequences
Two Maven builds exist in one repository until the prototype is retired. The platform never reuses prototype code (DEC-SSRF-RISK, CUR-02).
```

`docs/adr/ADR-002-two-module-core-adapters.md`:

```markdown
# ADR-002: Two-module core/adapters split

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: ARCH-03, ARCH-07, ARCH-01, ARCH-02, DEC-PLAN-FIXES

## Context
ARCH-03 asks for the smallest Maven structure that still enforces deployable and dependency boundaries. ARCH-07 says `comply-adapters` is split only when a measured dependency, build-time or ownership problem appears.

## Options
1. One module per technology (persistence, AI, observability, fetch).
2. `comply-core` (pure Java) plus a single `comply-adapters`, three runtime roots and a checker module.
3. A single module, with boundaries enforced only by ArchUnit.

## Decision
Option 2. Maven enforces core → nothing and adapters → core. ArchUnit enforces package rules inside modules. Persistence uses Spring JDBC `JdbcClient` with explicit SQL instead of JPA, so RLS context, insert-only tables and compare-and-set updates stay visible in code (DEC-PLAN-FIXES).

## Split trigger (ARCH-07)
Split `comply-adapters` only when one of these is measured and recorded in a new ADR:
- adapter build time exceeds 3 minutes in CI;
- a runtime image pulls in a dependency it never uses, and that dependency is larger than 20 MB;
- two teams own different adapters.

## Consequences
Every runtime carries all adapter classes. ArchUnit, not Maven, prevents a runtime from using another runtime's packages.
```

`docs/adr/ADR-003-rls-plus-application-tenant-filters.md`:

```markdown
# ADR-003: PostgreSQL RLS plus application tenant filters

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: SEC-02, SEC-03, SEC-04, SEC-08, ARCH-23, INV-05, FR-12

## Context
Tenant isolation must hold in every persistence path (FR-12). A missing `WHERE tenant_id = ?` must not leak data.

## Options
1. Application filters only.
2. A database or schema per tenant.
3. Shared tables with `tenant_id` in every key, `ENABLE` + `FORCE ROW LEVEL SECURITY`, policies on `comply.current_tenant_id()`, plus a service guard (`TenantGuard`) and repository predicates.

## Decision
Option 3. The tenant comes from the authenticated identity only. It is set transaction-locally with `set_config('app.tenant_id', ?, true)`. Missing context fails closed: `current_tenant_id()` returns NULL, so no rows are visible and writes are rejected. Runtime roles are NOLOGIN groups without BYPASSRLS. Flyway runs as a separate migrator login.

## Consequences
Every tenant query runs in a transaction opened by `TenantScopedJdbc`. Tests use non-superuser logins, because superusers bypass RLS.
```

`docs/adr/ADR-004-gcp-identity-platform.md`:

```markdown
# ADR-004: GCP Identity Platform for authentication

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: DEC-IDP, SEC-01, INV-07

## Context
`tenantId` must come only from the authenticated identity (SEC-01, INV-07).

## Options
1. A self-hosted OIDC provider (Keycloak). This means operating another stateful service.
2. GCP Identity Platform multi-tenancy, where the ID token carries the tenant claim (`firebase.tenant`).
3. Auth0 or Okta. This adds an external vendor and cost.

## Decision
Option 2. The core defines the `TenantAuthenticator` port. Phase 1 ships a deny-all production adapter and a test-only adapter. The prod profile refuses to start if the test adapter is on the classpath. The Identity Platform adapter (token verification, tenant claim → `TenantId`) arrives in Phase 4.

## References
- https://cloud.google.com/identity-platform/docs/multi-tenancy-authentication (fetched on the date recorded during Task 15 Step 2)
```

`docs/adr/ADR-005-custom-predicate-ast-kleene.md`:

```markdown
# ADR-005: Custom predicate AST with Kleene three-valued logic

- Status: Accepted (Phase 1 record, implemented in Phase 4, 2026-11-07)
- Requirements: DEC-AST

## Context
Rule applicability must evaluate to true, false or unknown when context facts are missing. The results must be explainable and deterministic.

## Options
1. CEL. Two-valued, and adds a dependency to the core.
2. Drools. Heavy, and its rule state is opaque.
3. A typed JSON predicate AST evaluated in pure Java with Kleene logic.

## Decision
Option 3, in `comply-core` (`rules` context). Unknown propagates by the Kleene tables. Every evaluation records which facts were missing.

## Consequences
The grammar is owned and versioned by this project (ruleset_version). Its tests arrive in Phase 4.
```

`docs/adr/ADR-006-transactional-outbox.md`:

```markdown
# ADR-006: Transactional outbox with fast path and scheduled drain

- Status: Accepted (Phase 1 table and writer, relay in Phase 4, 2026-11-07)
- Requirements: REL-02, DATA-19

## Context
A business change and its event must not diverge when Pub/Sub is unavailable.

## Options
1. Publish directly after commit. The event is lost if the process dies.
2. Change data capture. Another moving part.
3. An outbox row in the same transaction, a fast-path publish after commit, and a scheduled drain of unpublished rows.

## Decision
Option 3. `comply.outbox_event` is tenant-scoped under RLS, keyed by `(tenant_id, event_id)`, and inserts are idempotent. The payload is bounded to 2048 bytes and carries references only. Consumers must be idempotent because delivery is at least once.
```

`docs/adr/ADR-007-no-redis-vector-gke-workflow-agent-framework.md`:

```markdown
# ADR-007: No Redis, vector database, GKE, workflow engine or agent framework in the MVP

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: NG-07, NG-08, NG-09, ARCH-09, DATA-33, DATA-35, ING-23

## Context
Each extra platform adds operations, cost and another place where tenant data can leak.

## Decision
- NG-07: no GKE or Kubernetes. Cloud Run services and jobs only.
- NG-08: no multi-region active-active. A single region, with regional Cloud SQL HA in prod.
- NG-09 and DATA-33: no dedicated vector database, managed RAG product, embeddings or vector indexes until a measured retrieval requirement exists.
- DATA-35: no analytics or warehouse copies until a named metric cannot be served safely from the system of record.
- ING-23: no Redis. Idempotency and leases live in PostgreSQL.
- ARCH-09: none of the above, and no workflow engine or agent framework, without a new ADR that names the measured need.

## Revisit trigger
A load test (Phase 5) or a retrieval-quality evaluation shows that a named requirement cannot be met with PostgreSQL and Cloud Run. The new ADR must cite that measurement (PROC-05).
```

`docs/adr/ADR-008-content-addressed-gcs-raw-store.md`:

```markdown
# ADR-008: Content-addressed, create-only GCS raw store

- Status: Accepted (Phase 1 record, implemented in Phase 2, 2026-11-07)
- Requirements: DATA-36, GCP-06

## Context
Raw retrievals from allow-listed authorities must be immutable and provably identical to what was fetched.

## Decision
Objects are named by `sha256:<hex>` (`ContentHash`) and written with a create-only precondition. The bucket uses retention and lifecycle policies referenced by `DispositionPolicyId`, never by durations in code (DATA-27). The `RawArtifactStore` port exists from Phase 1; the GCS adapter arrives in Phase 2.
```

`docs/adr/ADR-009-deterministic-workflow-bounded-agents.md`:

```markdown
# ADR-009: Deterministic workflow with bounded agent stages (no ADK in the MVP)

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: NG-06

## Context
NG-06 excludes a generic agent swarm. Model output must never become a published rule without validation and human approval.

## Options
1. An agent framework (ADK or similar) orchestrating open-ended tool use.
2. A deterministic pipeline in which model calls are bounded stages behind the `ModelGateway` port: fixed prompt version, maximum output tokens, schema-validated output and a feature flag.

## Decision
Option 2. There is no agent framework dependency. Each stage records `prompt_version` and `model_id`. Phase 3 adds the extraction-proposal stage behind a flag.
```

`docs/adr/ADR-010-twelve-factor-alignment.md`:

```markdown
# ADR-010: Twelve-factor alignment record

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: TF-01, TF-06, TF-02, TF-03, TF-04, TF-05, TF-07, TF-08, TF-10, TF-11

| Factor | Requirement | How it is met | Evidence |
|---|---|---|---|
| Codebase | TF-01 | One repository. The `platform/` reactor has independently deployable `comply-api`, `comply-ingestion` and `comply-scan-worker` | `ReactorStructureTest` |
| Dependencies | TF-02 | Maven wrapper; versions pinned by the Boot parent and parent POM; Enforcer `requirePluginVersions` | Enforcer, CI |
| Config | TF-03 | Environment variables and Secret Manager; no secrets in the repository | gitleaks, `CredentialHygieneTest` |
| Backing services | TF-04 | Cloud SQL, GCS, Pub/Sub and Vertex only behind core ports | `CoreRecordsPresenceTest`, ArchUnit |
| Build, release, run | TF-05 | Immutable images pinned by digest; `/actuator/info` binds build and schema version | `InfraPolicyTest`, `ApiRuntimeIT` |
| Processes | TF-06 | Stateless API and workers; the ingestion job writes no local files; durable state lives in PostgreSQL and GCS | `IngestionJobIT` |
| Port binding | TF-07 | Each service exposes HTTP health and metrics | `ApiRuntimeIT`, `ScanWorkerIT` |
| Concurrency | TF-08 | Cloud Run max instances × bounded Hikari pools and Tomcat threads | `InfraPolicyTest` |
| Disposability | TF-09 | Graceful shutdown; redelivery safety (Phase 4) | Phase 4 plan |
| Dev/prod parity | TF-10 | PostgreSQL 16 in Testcontainers, the same as Cloud SQL | `SchemaIT` |
| Logs | TF-11 | JSON event stream on stdout only | `ObservabilityIT`, `LoggingConfigurationTest` |
| Admin processes | TF-12 | Migrations, publication and backfill as audited one-off jobs (Phase 3) | Phase 3 plan |
```

`docs/adr/ADR-011-cloud-sql-sizing-connection-budget.md`:

```markdown
# ADR-011: Cloud SQL sizing and connection budget (no managed pooling)

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: GCP-13, REL-09, TF-08, GCP-05

## Context
Cloud Run scales instances, and each instance holds a Hikari pool. Unbounded scaling exhausts PostgreSQL connections (REL-09). The default `max_connections` depends on instance memory, so it is not a stable contract.

## Options
1. Enable Cloud SQL managed connection pooling. This requires the Enterprise Plus edition and costs more than the MVP needs.
2. Run PgBouncer as a sidecar or separate service. Another component to operate.
3. Use the Enterprise edition, set `max_connections` explicitly, and cap every runtime's instances × pool so the sum stays under it.

## Decision
Option 3 (GCP-13: no Enterprise Plus solely for pooling). `max_connections = 50`, set as a database flag in Terraform.

| Consumer | Max instances | Pool | Connections |
|---|---|---|---|
| comply-api | 3 | 5 | 15 |
| comply-scan-worker | 2 | 5 | 10 |
| comply-ingestion (job, parallelism 1) | 1 | 2 | 2 |
| Flyway migrator (one per API instance at startup) | 3 | 1 | 3 |
| Reserved for Cloud SQL maintenance and an operator session | — | — | 3 |
| **Total** | | | **33 ≤ 50** |

`InfraPolicyTest.REL09_TF08_connectionBudgetStaysBelowCloudSqlMaxConnections` recomputes this table from the Terraform environment files and the runtime `application.yaml` files on every build.

## Revisit trigger
The Phase 5 load test shows pool wait time above 100 ms at the target load. Then raise the tier and `max_connections` together, or write a new ADR for pooling.

## References
- https://cloud.google.com/sql/docs/postgres/flags
- https://cloud.google.com/sql/docs/postgres/managed-connection-pooling
- https://cloud.google.com/sql/docs/postgres/editions-intro

(Each URL is followed by the fetched-on date recorded in Task 15 Step 2.)
```

- [ ] **Step 4: Run the checker and confirm the A rows are verified**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`, then the `grep` from Step 1.
Expected: every listed row shows state `verified`.

- [ ] **Step 5: Commit (only when the human authorizes)**

```bash
git add docs/adr
git commit -m "Record Phase 1 architecture decisions ADR-001 to ADR-011"
```

---

## Task 16: Terraform baseline (validated, never planned or applied)

**Files:**
- Modify: `.gitignore` (append Terraform entries)
- Create: `infra/terraform/modules/project-services/main.tf`
- Create: `infra/terraform/modules/iam/main.tf`
- Create: `infra/terraform/modules/wif-github/main.tf`
- Create: `infra/terraform/modules/artifact-registry/main.tf`
- Create: `infra/terraform/modules/secrets/main.tf`
- Create: `infra/terraform/modules/network/main.tf`
- Create: `infra/terraform/modules/cloudsql/main.tf`
- Create: `infra/terraform/modules/cloudrun-service/main.tf`
- Create: `infra/terraform/modules/monitoring/main.tf`
- Create: `infra/terraform/modules/comply-stack/main.tf`
- Create: `infra/terraform/env/dev/main.tf`, `infra/terraform/env/prod/main.tf`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java`

**Interfaces:**
- Consumes:
  - The pool sizes in the three runtime `application.yaml` files (Tasks 12 and 14)
  - ADR-011's budget
  - `RepoPaths.repoRoot()` (Task 1)
- Produces:
  - `module "comply-stack"`, with inputs `project_id`, `region`, `github_repository`, `api_image`, `scan_worker_image`, `sql_tier`, `sql_availability_type`, `max_connections`, `api_max_instances`, `scan_worker_max_instances` and `notification_channels`
  - Two thin environments that set those inputs as literal numbers. The policy test parses them.

**Safety:** Run `terraform fmt`, `init -backend=false` and `validate` only. Never run `plan`, `apply` or `import`, and never authenticate to GCP (PRE-05).

- [ ] **Step 1: Write the failing policy tests**

`InfraPolicyTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class InfraPolicyTest {

    static final Path TF = RepoPaths.repoRoot().resolve("infra/terraform");
    static final int RESERVED_CONNECTIONS = 3;
    static final int INGESTION_PARALLELISM = 1;

    static String module(String name) throws IOException {
        return Files.readString(TF.resolve("modules").resolve(name).resolve("main.tf"));
    }

    static String env(String name) throws IOException {
        return Files.readString(TF.resolve("env").resolve(name).resolve("main.tf"));
    }

    static String allTerraform() throws IOException {
        try (Stream<Path> files = Files.walk(TF)) {
            StringBuilder all = new StringBuilder();
            for (Path f : files.filter(p -> p.toString().endsWith(".tf"))
                    .filter(p -> !p.toString().contains("/.terraform/")).sorted().toList()) {
                all.append(Files.readString(f)).append('\n');
            }
            return all.toString();
        }
    }

    static int intSetting(String text, String key) {
        Matcher m = Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*=\\s*(\\d+)\\s*$").matcher(text);
        assertThat(m.find()).as("literal numeric setting %s", key).isTrue();
        return Integer.parseInt(m.group(1));
    }

    static int poolSize(String runtime) throws IOException {
        String yaml = Files.readString(RepoPaths.platformRoot()
                .resolve(runtime).resolve("src/main/resources/application.yaml"));
        Matcher m = Pattern.compile("maximum-pool-size:\\s*(\\d+)").matcher(yaml);
        assertThat(m.find()).as("%s maximum-pool-size", runtime).isTrue();
        return Integer.parseInt(m.group(1));
    }

    @Test
    @Tag("GCP-01")
    @Tag("GCP-09")
    void GCP01_GCP09_cloudRunServicesCanScaleToZeroAreBoundedAndRequireDigestPinnedImages() throws IOException {
        String run = module("cloudrun-service");

        assertThat(run).contains("min_instance_count = var.min_instances", "max_instance_count = var.max_instances")
                .containsPattern("variable \"min_instances\"[^}]*default\\s*=\\s*0")
                .contains("@sha256:[0-9a-f]{64}$");
        assertThat(module("artifact-registry")).contains("immutable_tags = true");
    }

    @Test
    @Tag("GCP-05")
    @Tag("GCP-13")
    void GCP05_GCP13_cloudSqlIsEnterprisePostgres16WithRecoveryAndNoManagedPooling() throws IOException {
        String sql = module("cloudsql");

        assertThat(sql).contains("database_version    = \"POSTGRES_16\"", "edition           = \"ENTERPRISE\"",
                "point_in_time_recovery_enabled = true", "name  = \"max_connections\"");
        assertThat(allTerraform()).doesNotContain("ENTERPRISE_PLUS", "connection_pool_config");
    }

    @Test
    @Tag("GCP-08")
    @Tag("SEC-20")
    void GCP08_SEC20_infrastructureHoldsNoCredentialsAndCiUsesWorkloadIdentityFederation() throws IOException {
        String all = allTerraform();
        String wif = module("wif-github");

        assertThat(all).doesNotContainPattern("(?m)^\\s*(secret_data|password|private_key)\\s*=");
        assertThat(wif).contains("issuer_uri = \"https://token.actions.githubusercontent.com\"")
                .contains("attribute_condition")
                .contains("assertion.repository ==");
    }

    @Test
    @Tag("GCP-10")
    @Tag("GCP-11")
    @Tag("SEC-21")
    void GCP10_GCP11_SEC21_eachWorkloadHasItsOwnKeylessLeastPrivilegeServiceAccount() throws IOException {
        String iam = module("iam");
        String all = allTerraform();

        for (String account : List.of("api", "ingestion", "scan", "deploy", "publisher")) {
            assertThat(iam).containsPattern("(?m)^\\s*" + account + "\\s*=\\s*\\[");
        }
        assertThat(all).doesNotContain("google_service_account_key", "roles/owner", "roles/editor");
        assertThat(module("project-services")).contains("run.googleapis.com", "sqladmin.googleapis.com");
        assertThat(env("dev")).contains("../../modules/comply-stack");
        assertThat(env("prod")).contains("../../modules/comply-stack");
    }

    @Test
    @Tag("REL-09")
    @Tag("TF-08")
    void REL09_TF08_connectionBudgetStaysBelowCloudSqlMaxConnections() throws IOException {
        int apiPool = poolSize("comply-api");
        int workerPool = poolSize("comply-scan-worker");
        int ingestionPool = poolSize("comply-ingestion");

        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            int apiInstances = intSetting(env, "api_max_instances");
            int workerInstances = intSetting(env, "scan_worker_max_instances");
            int maxConnections = intSetting(env, "max_connections");
            int budget = apiInstances * apiPool + workerInstances * workerPool
                    + INGESTION_PARALLELISM * ingestionPool + apiInstances + RESERVED_CONNECTIONS;

            assertThat(budget).as("%s connection budget vs max_connections", name).isLessThanOrEqualTo(maxConnections);
        }
    }

    @Test
    @Tag("OBS-15")
    void OBS15_alertPoliciesCoverPoolSaturationCpuMemoryAndRestarts() throws IOException {
        String monitoring = module("monitoring");

        assertThat(monitoring).contains(
                "cloudsql.googleapis.com/database/postgresql/num_backends",
                "run.googleapis.com/container/cpu/utilizations",
                "run.googleapis.com/container/memory/utilizations",
                "logging.googleapis.com/user/comply_container_failures");
        assertThat(monitoring.split("resource \"google_monitoring_alert_policy\"", -1)).hasSize(5);
    }
}
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-traceability-check -am -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL in every test with `NoSuchFileException: …/infra/terraform/modules/…/main.tf`. `REL09_TF08…` fails on the env file.

- [ ] **Step 3: Ignore Terraform local state**

Append this to `.gitignore`:

```gitignore

# Terraform (local working state only; the lock file is committed)
.terraform/
*.tfstate
*.tfstate.*
*.tfplan
crash.log
*.auto.tfvars
terraform.tfvars
```

- [ ] **Step 4: Write the modules**

`infra/terraform/modules/project-services/main.tf`:

```hcl
# implements: GCP-10
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

locals {
  services = [
    "artifactregistry.googleapis.com",
    "cloudtrace.googleapis.com",
    "compute.googleapis.com",
    "iam.googleapis.com",
    "iamcredentials.googleapis.com",
    "logging.googleapis.com",
    "monitoring.googleapis.com",
    "run.googleapis.com",
    "secretmanager.googleapis.com",
    "servicenetworking.googleapis.com",
    "sqladmin.googleapis.com",
    "sts.googleapis.com",
  ]
}

resource "google_project_service" "this" {
  for_each           = toset(local.services)
  project            = var.project_id
  service            = each.value
  disable_on_destroy = false
}
```

`infra/terraform/modules/iam/main.tf`:

```hcl
# implements: SEC-21, GCP-10, GCP-11
# One service account per workload; predefined least-privilege roles only; no keys are ever created.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

locals {
  roles = {
    api       = ["roles/cloudsql.client", "roles/logging.logWriter", "roles/monitoring.metricWriter", "roles/cloudtrace.agent"]
    ingestion = ["roles/cloudsql.client", "roles/logging.logWriter", "roles/monitoring.metricWriter", "roles/cloudtrace.agent"]
    scan      = ["roles/cloudsql.client", "roles/logging.logWriter", "roles/monitoring.metricWriter", "roles/cloudtrace.agent"]
    publisher = ["roles/cloudsql.client", "roles/logging.logWriter"]
    deploy    = ["roles/run.developer", "roles/artifactregistry.writer"]
  }
  bindings = flatten([
    for account, roles in local.roles : [for role in roles : { account = account, role = role }]
  ])
}

resource "google_service_account" "this" {
  for_each     = local.roles
  project      = var.project_id
  account_id   = "comply-${each.key}"
  display_name = "comply ${each.key} workload"
}

resource "google_project_iam_member" "this" {
  for_each = { for b in local.bindings : "${b.account}/${b.role}" => b }
  project  = var.project_id
  role     = each.value.role
  member   = "serviceAccount:${google_service_account.this[each.value.account].email}"
}

# The deploy identity may deploy revisions that run as the runtime accounts, and nothing else.
resource "google_service_account_iam_member" "deploy_acts_as_runtime" {
  for_each           = toset(["api", "ingestion", "scan"])
  service_account_id = google_service_account.this[each.key].name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.this["deploy"].email}"
}

output "emails" {
  value = { for k, sa in google_service_account.this : k => sa.email }
}

output "deploy_account_name" {
  value = google_service_account.this["deploy"].name
}
```

`infra/terraform/modules/wif-github/main.tf`:

```hcl
# implements: SEC-20, GCP-11
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "github_repository" {
  type        = string
  description = "owner/name of the only repository allowed to impersonate the deploy account"
  validation {
    condition     = can(regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$", var.github_repository))
    error_message = "github_repository must be owner/name."
  }
}

variable "deploy_account_name" {
  type = string
}

resource "google_iam_workload_identity_pool" "github" {
  project                   = var.project_id
  workload_identity_pool_id = "github"
  display_name              = "GitHub Actions"
}

resource "google_iam_workload_identity_pool_provider" "github" {
  project                            = var.project_id
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-oidc"
  attribute_mapping = {
    "google.subject"       = "assertion.sub"
    "attribute.repository" = "assertion.repository"
    "attribute.ref"        = "assertion.ref"
  }
  attribute_condition = "assertion.repository == \"${var.github_repository}\" && assertion.ref == \"refs/heads/main\""
  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

resource "google_service_account_iam_member" "deploy_via_wif" {
  service_account_id = var.deploy_account_name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.repository/${var.github_repository}"
}

output "provider_name" {
  value = google_iam_workload_identity_pool_provider.github.name
}
```

`infra/terraform/modules/artifact-registry/main.tf`:

```hcl
# implements: GCP-09, TF-05
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

resource "google_artifact_registry_repository" "images" {
  project       = var.project_id
  location      = var.region
  repository_id = "comply"
  format        = "DOCKER"
  docker_config {
    immutable_tags = true
  }
}

output "repository" {
  value = "${var.region}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.images.repository_id}"
}
```

`infra/terraform/modules/secrets/main.tf`:

```hcl
# implements: GCP-08, TF-03
# Secret containers only. Values are added out of band by an operator; Terraform state never holds them.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "accessors" {
  type        = map(list(string))
  description = "secret id -> workload account keys (api, scan, ingestion, ...) allowed to read it"
}

variable "service_account_emails" {
  type = map(string)
}

locals {
  grants = flatten([
    for secret, accounts in var.accessors : [for account in accounts : { secret = secret, account = account }]
  ])
}

resource "google_secret_manager_secret" "this" {
  for_each  = var.accessors
  project   = var.project_id
  secret_id = each.key
  replication {
    auto {}
  }
}

resource "google_secret_manager_secret_iam_member" "accessor" {
  for_each  = { for g in local.grants : "${g.secret}/${g.account}" => g }
  project   = var.project_id
  secret_id = google_secret_manager_secret.this[each.value.secret].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${var.service_account_emails[each.value.account]}"
}

output "ids" {
  value = { for k, s in google_secret_manager_secret.this : k => s.secret_id }
}
```

`infra/terraform/modules/network/main.tf`:

```hcl
# implements: GCP-10
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

resource "google_compute_network" "vpc" {
  project                 = var.project_id
  name                    = "comply"
  auto_create_subnetworks = false
}

resource "google_compute_subnetwork" "run" {
  project                  = var.project_id
  name                     = "comply-run"
  region                   = var.region
  network                  = google_compute_network.vpc.id
  ip_cidr_range            = "10.10.0.0/24"
  private_ip_google_access = true
}

resource "google_compute_global_address" "sql" {
  project       = var.project_id
  name          = "comply-sql-range"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 20
  network       = google_compute_network.vpc.id
}

resource "google_service_networking_connection" "sql" {
  network                 = google_compute_network.vpc.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.sql.name]
}

output "network_id" {
  value = google_compute_network.vpc.id
}

output "subnetwork_id" {
  value = google_compute_subnetwork.run.id
}

output "peering_id" {
  value = google_service_networking_connection.sql.id
}
```

`infra/terraform/modules/cloudsql/main.tf`:

```hcl
# implements: GCP-05, GCP-13, REL-09, TF-08
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "network_id" {
  type = string
}

variable "tier" {
  type = string
}

variable "availability_type" {
  type = string
  validation {
    condition     = contains(["ZONAL", "REGIONAL"], var.availability_type)
    error_message = "availability_type must be ZONAL or REGIONAL."
  }
}

variable "max_connections" {
  type        = number
  description = "Explicit cap; ADR-011 budget is checked against it by InfraPolicyTest"
}

resource "google_sql_database_instance" "main" {
  project             = var.project_id
  name                = "comply-pg"
  region              = var.region
  database_version    = "POSTGRES_16"
  deletion_protection = true

  settings {
    edition           = "ENTERPRISE"
    tier              = var.tier
    availability_type = var.availability_type

    backup_configuration {
      enabled                        = true
      point_in_time_recovery_enabled = true
    }

    ip_configuration {
      ipv4_enabled    = false
      private_network = var.network_id
      ssl_mode        = "ENCRYPTED_ONLY"
    }

    database_flags {
      name  = "max_connections"
      value = tostring(var.max_connections)
    }

    insights_config {
      query_insights_enabled = true
    }
  }
}

resource "google_sql_database" "comply" {
  project  = var.project_id
  instance = google_sql_database_instance.main.name
  name     = "comply"
}

output "private_ip" {
  value = google_sql_database_instance.main.private_ip_address
}
```

`infra/terraform/modules/cloudrun-service/main.tf`:

```hcl
# implements: GCP-01, GCP-09, TF-05, TF-07, TF-08, REL-09
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "name" {
  type = string
}

variable "image" {
  type        = string
  description = "Immutable image reference pinned by digest"
  validation {
    condition     = can(regex("@sha256:[0-9a-f]{64}$", var.image))
    error_message = "image must be pinned by digest (…@sha256:<64 hex>)."
  }
}

variable "service_account_email" {
  type = string
}

variable "subnetwork_id" {
  type = string
}

variable "min_instances" {
  type    = number
  default = 0
}

variable "max_instances" {
  type = number
  validation {
    condition     = var.max_instances >= 1 && var.max_instances <= 10
    error_message = "max_instances must be between 1 and 10 (connection budget, ADR-011)."
  }
}

variable "max_concurrency" {
  type    = number
  default = 20
}

variable "ingress" {
  type    = string
  default = "INGRESS_TRAFFIC_ALL"
}

variable "env" {
  type    = map(string)
  default = {}
}

variable "secret_env" {
  type        = map(string)
  default     = {}
  description = "environment variable name -> Secret Manager secret id"
}

resource "google_cloud_run_v2_service" "this" {
  project  = var.project_id
  name     = var.name
  location = var.region
  ingress  = var.ingress

  template {
    service_account                  = var.service_account_email
    max_instance_request_concurrency = var.max_concurrency

    scaling {
      min_instance_count = var.min_instances
      max_instance_count = var.max_instances
    }

    vpc_access {
      egress = "PRIVATE_RANGES_ONLY"
      network_interfaces {
        subnetwork = var.subnetwork_id
      }
    }

    containers {
      image = var.image

      resources {
        limits = {
          cpu    = "1"
          memory = "1Gi"
        }
      }

      dynamic "env" {
        for_each = var.env
        content {
          name  = env.key
          value = env.value
        }
      }

      dynamic "env" {
        for_each = var.secret_env
        content {
          name = env.key
          value_source {
            secret_key_ref {
              secret  = env.value
              version = "latest"
            }
          }
        }
      }

      startup_probe {
        period_seconds    = 5
        failure_threshold = 24
        http_get {
          path = "/actuator/health/readiness"
        }
      }

      liveness_probe {
        http_get {
          path = "/actuator/health/liveness"
        }
      }
    }
  }
}

output "uri" {
  value = google_cloud_run_v2_service.this.uri
}
```

`infra/terraform/modules/monitoring/main.tf`:

```hcl
# implements: OBS-15
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "max_connections" {
  type = number
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

resource "google_logging_metric" "container_failures" {
  project = var.project_id
  name    = "comply_container_failures"
  filter  = "resource.type=\"cloud_run_revision\" AND log_id(\"run.googleapis.com/varlog/system\") AND severity>=ERROR"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

resource "google_monitoring_alert_policy" "db_connection_saturation" {
  project               = var.project_id
  display_name          = "comply: Cloud SQL connections above 80% of max_connections"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "num_backends high"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/postgresql/num_backends\""
      comparison      = "COMPARISON_GT"
      threshold_value = floor(var.max_connections * 0.8)
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "cpu" {
  project               = var.project_id
  display_name          = "comply: Cloud Run CPU above 80%"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "cpu utilization p99"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"run.googleapis.com/container/cpu/utilizations\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_99"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "memory" {
  project               = var.project_id
  display_name          = "comply: Cloud Run memory above 85%"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "memory utilization p99"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"run.googleapis.com/container/memory/utilizations\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.85
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_99"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "restarts" {
  project               = var.project_id
  display_name          = "comply: Cloud Run container failures or restarts"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "system log errors"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.container_failures.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 2
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }
}
```

The `OBS15…` test looks for the literal `logging.googleapis.com/user/comply_container_failures`. Because the filter above interpolates the metric name, add this comment line directly above `resource "google_monitoring_alert_policy" "restarts"`:

```hcl
# Restart alert reads logging.googleapis.com/user/comply_container_failures (log-based metric above).
```

`infra/terraform/modules/comply-stack/main.tf`:

```hcl
# implements: GCP-10, REL-09, TF-08, SEC-21
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "github_repository" {
  type = string
}

variable "api_image" {
  type = string
}

variable "scan_worker_image" {
  type = string
}

variable "sql_tier" {
  type = string
}

variable "sql_availability_type" {
  type = string
}

variable "max_connections" {
  type = number
}

variable "api_max_instances" {
  type = number
}

variable "scan_worker_max_instances" {
  type = number
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

module "services" {
  source     = "../project-services"
  project_id = var.project_id
}

module "iam" {
  source     = "../iam"
  project_id = var.project_id
  depends_on = [module.services]
}

module "wif" {
  source              = "../wif-github"
  project_id          = var.project_id
  github_repository   = var.github_repository
  deploy_account_name = module.iam.deploy_account_name
}

module "registry" {
  source     = "../artifact-registry"
  project_id = var.project_id
  region     = var.region
  depends_on = [module.services]
}

module "secrets" {
  source                 = "../secrets"
  project_id             = var.project_id
  service_account_emails = module.iam.emails
  accessors = {
    "comply-db-api-password"       = ["api"]
    "comply-db-migrator-password"  = ["api"]
    "comply-db-worker-password"    = ["scan"]
    "comply-db-ingestion-password" = ["ingestion"]
    "comply-tenant-ref-key"        = ["api"]
  }
  depends_on = [module.services]
}

module "network" {
  source     = "../network"
  project_id = var.project_id
  region     = var.region
  depends_on = [module.services]
}

module "cloudsql" {
  source            = "../cloudsql"
  project_id        = var.project_id
  region            = var.region
  network_id        = module.network.network_id
  tier              = var.sql_tier
  availability_type = var.sql_availability_type
  max_connections   = var.max_connections
  depends_on        = [module.network]
}

module "api" {
  source                = "../cloudrun-service"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-api"
  image                 = var.api_image
  service_account_email = module.iam.emails["api"]
  subnetwork_id         = module.network.subnetwork_id
  max_instances         = var.api_max_instances
  max_concurrency       = 20
  env = {
    SPRING_PROFILES_ACTIVE = "prod"
    COMPLY_DB_URL          = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply"
    COMPLY_DB_USER         = "comply_api"
    COMPLY_MIGRATOR_USER   = "comply_migrator"
  }
  secret_env = {
    COMPLY_DB_PASSWORD       = module.secrets.ids["comply-db-api-password"]
    COMPLY_MIGRATOR_PASSWORD = module.secrets.ids["comply-db-migrator-password"]
    COMPLY_TENANT_REF_KEY    = module.secrets.ids["comply-tenant-ref-key"]
  }
}

module "scan_worker" {
  source                = "../cloudrun-service"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-scan-worker"
  image                 = var.scan_worker_image
  service_account_email = module.iam.emails["scan"]
  subnetwork_id         = module.network.subnetwork_id
  max_instances         = var.scan_worker_max_instances
  max_concurrency       = 8
  ingress               = "INGRESS_TRAFFIC_INTERNAL_ONLY"
  env = {
    SPRING_PROFILES_ACTIVE = "prod"
    COMPLY_DB_URL          = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply"
    COMPLY_DB_USER         = "comply_worker"
  }
  secret_env = {
    COMPLY_DB_PASSWORD = module.secrets.ids["comply-db-worker-password"]
  }
}

module "monitoring" {
  source                = "../monitoring"
  project_id            = var.project_id
  max_connections       = var.max_connections
  notification_channels = var.notification_channels
  depends_on            = [module.services]
}
```

The ingestion Cloud Run job is not provisioned until Phase 2 (GCP-02 is a P2 row). ADR-011 still reserves its connections, and so does `InfraPolicyTest` (`INGESTION_PARALLELISM`).

- [ ] **Step 5: Write the environments**

`infra/terraform/env/dev/main.tf`:

```hcl
# implements: GCP-10, REL-09, TF-08, PRE-05
# Validate only (terraform init -backend=false && terraform validate). plan/apply require explicit human approval.
terraform {
  required_version = ">= 1.6"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.0"
    }
  }
  backend "gcs" {}
}

variable "project_id" {
  type = string
}

variable "region" {
  type    = string
  default = "us-central1"
}

variable "github_repository" {
  type = string
}

variable "api_image" {
  type = string
}

variable "scan_worker_image" {
  type = string
}

provider "google" {
  project = var.project_id
  region  = var.region
}

module "stack" {
  source                    = "../../modules/comply-stack"
  project_id                = var.project_id
  region                    = var.region
  github_repository         = var.github_repository
  api_image                 = var.api_image
  scan_worker_image         = var.scan_worker_image
  sql_tier                  = "db-custom-1-3840"
  sql_availability_type     = "ZONAL"
  max_connections           = 50
  api_max_instances         = 1
  scan_worker_max_instances = 1
}
```

`infra/terraform/env/prod/main.tf`:

```hcl
# implements: GCP-10, REL-09, TF-08, PRE-05
# Validate only (terraform init -backend=false && terraform validate). plan/apply require explicit human approval.
terraform {
  required_version = ">= 1.6"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.0"
    }
  }
  backend "gcs" {}
}

variable "project_id" {
  type = string
}

variable "region" {
  type    = string
  default = "us-central1"
}

variable "github_repository" {
  type = string
}

variable "api_image" {
  type = string
}

variable "scan_worker_image" {
  type = string
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

provider "google" {
  project = var.project_id
  region  = var.region
}

module "stack" {
  source                    = "../../modules/comply-stack"
  project_id                = var.project_id
  region                    = var.region
  github_repository         = var.github_repository
  api_image                 = var.api_image
  scan_worker_image         = var.scan_worker_image
  sql_tier                  = "db-custom-2-7680"
  sql_availability_type     = "REGIONAL"
  max_connections           = 50
  api_max_instances         = 3
  scan_worker_max_instances = 2
  notification_channels     = var.notification_channels
}
```

- [ ] **Step 6: Format and validate with Terraform (no credentials, no backend, no plan)**

Run:

```bash
docker run --rm -v "$PWD/infra/terraform:/tf" -w /tf hashicorp/terraform:1.9.8 fmt -recursive
for env in dev prod; do
  docker run --rm -v "$PWD/infra/terraform:/tf" -w /tf/env/$env hashicorp/terraform:1.9.8 init -backend=false -input=false
  docker run --rm -v "$PWD/infra/terraform:/tf" -w /tf/env/$env hashicorp/terraform:1.9.8 validate
done
docker run --rm -v "$PWD/infra/terraform:/tf" -w /tf hashicorp/terraform:1.9.8 fmt -check -recursive
```

Expected: `Success! The configuration is valid.` for both environments, and `fmt -check` exits 0.

`fmt` may realign `=` signs. If it changes the spacing inside `cloudsql/main.tf`, update the two literal strings in `GCP05_GCP13…` to match the formatted file exactly. This keeps the test checking the same facts and does not weaken it.

`init` creates `.terraform.lock.hcl` in each env directory. Commit the lock files (TF-02). `.terraform/` stays ignored.

- [ ] **Step 7: Run the policy tests and confirm they pass**

Run the Step 2 command.
Expected: PASS (6 tests).

- [ ] **Step 8: Prove the connection budget test bites (non-destructive)**

Temporarily change `api_max_instances = 3` to `api_max_instances = 8` in `env/prod/main.tf`.
Run the Step 2 command.
Expected: `REL09_TF08_connectionBudgetStaysBelowCloudSqlMaxConnections` FAILS with `prod connection budget vs max_connections`. The budget is 8×5 + 2×5 + 2 + 8 + 3 = 63, which is more than 50.
Restore `3` and re-run. Expected: PASS.

- [ ] **Step 9: Run the full build and commit (only when the human authorizes)**

Run: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1`
Expected: BUILD SUCCESS. `CodeScanner` picks up the `# implements:` lines in the `.tf` files and skips `/.terraform/`.

```bash
git add .gitignore infra/terraform platform/comply-traceability-check/src/test
git commit -m "Add validated Terraform baseline with keyless CI identity and connection budget"
```

---

## Task 17: CI `platform` job — secret scan, dependency scan, SBOM, build, Terraform validate

**Files:**
- Modify: `.github/workflows/ci.yml`. Append a `platform` job. The existing `build` job stays byte-identical.
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java`

**Interfaces:**
- Consumes:
  - `.gitleaks.toml` and `.gitleaksignore` (Task 2)
  - `Git.run` and `RepoPaths` (Task 1)
  - The Terraform validate commands (Task 16)
- Produces:
  - CI artifacts `traceability-matrix` (`platform/target/traceability/`) and `sbom` (`platform/target/bom.json`, `bom.xml`)
  - An optional repository secret `NVD_API_KEY`. Without it, the dependency scan is skipped with a visible warning.

- [ ] **Step 1: Write the failing tests**

`CiWorkflowTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class CiWorkflowTest {

    static final String CI = ".github/workflows/ci.yml";

    /** Text of a top-level job: from "  name:" up to the next two-space-indented key, or end of file. */
    static String job(String workflow, String name) {
        List<String> lines = workflow.lines().toList();
        StringBuilder block = new StringBuilder();
        boolean inside = false;
        for (String line : lines) {
            if (line.matches("^  [A-Za-z0-9_-]+:\\s*$")) {
                inside = line.trim().equals(name + ":");
            }
            if (inside) {
                block.append(line).append('\n');
            }
        }
        return block.toString();
    }

    @Test
    @Tag("SEC-19")
    @Tag("TF-02")
    @Tag("TF-05")
    void SEC19_TF02_TF05_platformJobScansSecretsAndDependenciesBuildsWithTheWrapperAndEmitsAnSbom() throws Exception {
        String platform = job(Files.readString(RepoPaths.repoRoot().resolve(CI)), "platform");

        assertThat(platform).isNotEmpty().contains(
                "fetch-depth: 0",
                "ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --exit-code 1",
                "org.owasp:dependency-check-maven:",
                "-DfailBuildOnCVSS=7",
                "org.cyclonedx:cyclonedx-maven-plugin:",
                "./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1",
                "hashicorp/setup-terraform@v3",
                "validate");
    }

    @Test
    @Tag("DEC-PROTO")
    void DECPROTO_prototypeBuildJobIsUnchangedFromMain() throws Exception {
        Path root = RepoPaths.repoRoot();
        String baseRef = System.getProperty("comply.prototype.base-ref", "origin/main");
        String base = Git.run(root, "show", baseRef + ":" + CI);
        String current = Files.readString(root.resolve(CI));

        assertThat(job(current, "build")).isNotEmpty().isEqualTo(job(base, "build"));
    }

    @Test
    @Tag("PRE-05")
    void PRE05_noWorkflowRunsTerraformPlanApplyOrImport() throws Exception {
        try (Stream<Path> workflows = Files.list(RepoPaths.repoRoot().resolve(".github/workflows"))) {
            for (Path workflow : workflows.toList()) {
                assertThat(Files.readString(workflow)).as(workflow.toString())
                        .doesNotContainPattern("terraform\\s+(-chdir=\\S+\\s+)?(plan|apply|import|destroy)\\b");
            }
        }
    }
}
```

- [ ] **Step 2: Run the tests and confirm the expected failure**

Run: `./platform/mvnw -B -f platform/pom.xml verify -pl comply-traceability-check -am -Dtest=CiWorkflowTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected:
- `SEC19_TF02_TF05…` FAILS because the platform job block is empty.
- `DECPROTO…` PASSES, since the job is not yet changed.
- `PRE05…` PASSES.

- [ ] **Step 3: Verify the pinned tool versions (PROC-06)**

Before you write the job, check the current release of each pinned tool on its official page:
- https://github.com/gitleaks/gitleaks/releases (v8.28.0, used since Task 2)
- https://github.com/jeremylong/DependencyCheck/releases (`dependency-check-maven`)
- https://github.com/CycloneDX/cyclonedx-maven-plugin/releases
- https://github.com/hashicorp/setup-terraform/releases

Use the latest stable `dependency-check-maven` and `cyclonedx-maven-plugin` versions where the text below says `12.1.0` and `2.9.1`. Record each version and the date you checked it in `docs/superpowers/evidence/P1-gate.md` (Task 18).

- [ ] **Step 4: Append the platform job**

Append this to `.github/workflows/ci.yml`, after the last line of the `build` job. Do not change anything above it.

```yaml

  platform:
    # implements: SEC-19, TF-02, TF-05
    # Platform reactor only. The prototype `build` job above is intentionally unchanged (DEC-PROTO).
    runs-on: ubuntu-latest
    permissions:
      contents: read
    env:
      NVD_API_KEY: ${{ secrets.NVD_API_KEY }}
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
          cache: maven

      - name: Secret scan (full history)
        run: docker run --rm -v "$PWD:/repo" -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --exit-code 1

      - name: Build, test and traceability
        run: ./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1 -Dcomply.prototype.base-ref=origin/main

      - name: Dependency scan (OWASP dependency-check)
        if: ${{ env.NVD_API_KEY != '' }}
        run: ./platform/mvnw -B -f platform/pom.xml org.owasp:dependency-check-maven:12.1.0:aggregate -DnvdApiKey="$NVD_API_KEY" -DfailBuildOnCVSS=7 -DskipTestScope=true

      - name: Dependency scan skipped
        if: ${{ env.NVD_API_KEY == '' }}
        run: echo "::warning::NVD_API_KEY secret is not set; OWASP dependency-check did not run"

      - name: SBOM (CycloneDX)
        run: ./platform/mvnw -B -f platform/pom.xml org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom

      - name: Set up Terraform
        uses: hashicorp/setup-terraform@v3
        with:
          terraform_version: 1.9.8
          terraform_wrapper: false

      - name: Terraform format and validate (no backend, no credentials)
        run: |
          terraform -chdir=infra/terraform fmt -check -recursive
          for env in dev prod; do
            terraform -chdir=infra/terraform/env/$env init -backend=false -input=false
            terraform -chdir=infra/terraform/env/$env validate
          done

      - name: Upload traceability matrix
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: traceability-matrix
          path: platform/target/traceability
          if-no-files-found: warn

      - name: Upload SBOM
        uses: actions/upload-artifact@v4
        with:
          name: sbom
          path: platform/target/bom.*
          if-no-files-found: error
```

- [ ] **Step 5: Run the tests and confirm they pass**

Run the Step 2 command.
Expected: PASS (3 tests).

- [ ] **Step 6: Prove the prototype-job guard bites (non-destructive)**

Temporarily change `run: mvn -B verify` in the `build` job to `run: mvn -B -q verify`.
Run the Step 2 command.
Expected: `DECPROTO_prototypeBuildJobIsUnchangedFromMain` FAILS.
Restore the line and re-run. Expected: PASS. Then run `git diff origin/main -- .github/workflows/ci.yml` and confirm that the diff contains only added lines below the `build` job.

- [ ] **Step 7: Run the SBOM goal locally once**

Run: `./platform/mvnw -B -f platform/pom.xml org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom`
Expected: BUILD SUCCESS, and `platform/target/bom.json` exists. Do not run dependency-check locally unless the human provides an NVD API key.

- [ ] **Step 8: Commit (only when the human authorizes)**

```bash
git add .github/workflows/ci.yml platform/comply-traceability-check/src/test
git commit -m "Add platform CI job with secret, dependency and SBOM scanning"
```

The workflow runs only when the human pushes. Remind them to add the `NVD_API_KEY` repository secret (Settings → Secrets and variables → Actions) so the dependency scan runs instead of only warning.

---

## Task 18: Phase 1 verification, evidence records and gate

**Files:**
- Create: `docs/superpowers/evidence/P0-discovery.md`
- Create: `docs/superpowers/evidence/P1-gate.md`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. Only the `Status` cells of verified P0, P1 and P1+ rows change, from `PLANNED` to `IMPLEMENTED`.

**Interfaces:**
- Consumes:
  - `platform/target/traceability/matrix.json` (Task 5)
  - The `EvidenceIndex.evidenceMentions(id)` rule: a `P` row is verified when some `docs/superpowers/evidence/*.md` file contains its ID.
- Produces: a gate-mode green build, which is the evidence for Phase 1 approval.

- [ ] **Step 1: Write the discovery record**

`docs/superpowers/evidence/P0-discovery.md`:

```markdown
# P0 discovery evidence (2026-11-07)

## PRE-03 — repository inventory read before design
Read: `AGENTS.md`, `Readme.md`, root `pom.xml`, `src/main/**`, `src/test/**` (23 tests), `.github/workflows/ci.yml`, `.github/copilot-instructions.md`, `Dockerfile`, `render.yaml`, `src/main/resources/application.properties`, `docs/`, and `git status` / `git log` at commit `0709258`.

## PRE-01 — plaintext database credential
Reported by location only. The value was never printed or used.
- `.github/copilot-instructions.md:524`
- `Readme.md:213`
- `src/main/resources/application.properties:13`

Each finding is identified by SHA-256 prefix and length in `platform/comply-traceability-check/src/test/resources/hygiene-allowlist.txt` or removed in Task 2. The human owns rotation and any history purge (DEC-CRED).

## PRE-02 — arbitrary outbound URL inputs
The prototype accepts a caller-supplied URL and fetches it server-side (spec §2, §12). This is recorded as DEC-SSRF-RISK: the prototype stays live on Render, the human owns the risk, and the platform never reuses that code. `ArchitectureTest` CUR-02 rules restrict `java.net.http`, `HttpURLConnection` and `URL` to `adapters.fetch` (Phase 2, allow-listed authority hosts only).

## DEC-SPEC — spec shape
One umbrella spec (`docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`) plus a short spec per later phase.

## DEC-SSRF-RISK
See PRE-02.

## PROC-08 — approval gates
Gate A (spec) was approved by the human on 2026-11-07 ("No, continue"). Gate B (this plan) was presented and execution waited for explicit approval. Execution stops after every phase.

## DEC-COMMIT
No commits are made unless the human explicitly asks. Commit messages carry no co-author or "Generated with" trailers.
```

- [ ] **Step 2: Run the full build and collect the numbers for the gate record**

Run:

```bash
./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1 | tee platform/target/p1-verify.log
grep -E "Tests run: [0-9]+, Failures" platform/target/p1-verify.log | tail -20
python3 -c "import json;d=json.load(open('platform/target/traceability/matrix.json'));import collections;print(collections.Counter(r['state'] for r in d['rows']));print(d['errors'])"
mvn -B verify | tee target-prototype.log | grep -E "Tests run:|BUILD"
```

Expected:
- BUILD SUCCESS for the platform. `errors` is `[]`.
- The state counter shows `open` only for P rows that are not yet cited by evidence, and for rows still `PLANNED`.
- Prototype: `Tests run: 23, Failures: 0`, BUILD SUCCESS.

Then delete `target-prototype.log` from the repository root. It is a scratch file. The root `target/` is the prototype's own build output and is ignored.

- [ ] **Step 3: Write the gate record with the observed values**

Each `«…»` below marks a value you copy from the Step 2 output or from Tasks 15 and 17. Step 4 fails if any marker remains.

`docs/superpowers/evidence/P1-gate.md`:

```markdown
# P1 gate evidence

## Build results («date»)
- Platform: `./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1` → BUILD SUCCESS; unit tests «n», integration tests «n», 0 failures.
- Prototype: `mvn -B verify` → `Tests run: 23, Failures: 0` (DEC-PROTO).
- Traceability: `platform/target/traceability/matrix.md`; no checker errors.

## PROC-01 — sources of truth
The executor followed `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (product) and `docs/superpowers/plans/2026-11-07-comply-crawler-normalizer-scan.md` (execution). Deviations: «none, or each deviation with the human's approval».

## PROC-03 — task checklist and decision log
The checklist is the plan's checkboxes. The decision log is the spec's session-decision rows (DEC-*) and `docs/adr/`.

## PROC-04 — no weakened tests
No assertion was removed or loosened to pass a build. Test text adjusted to formatter output (Task 16 Step 6): «none, or the exact change».

## PROC-05 — no unmeasured claims
Phase 1 makes no latency, cost or durability claims. The connection budget in ADR-011 is arithmetic checked by `InfraPolicyTest`. Load and cost measurements are Phase 5.

## PROC-06 — official documentation checked
- Cloud SQL flags / managed pooling / editions, and Identity Platform multi-tenancy: «URLs and fetched-on dates from Task 15 Step 2».
- Tool versions: gitleaks «v», dependency-check-maven «v», cyclonedx-maven-plugin «v», setup-terraform «v», checked «date».

## PROC-07 — small reviewable commits only when asked
Commits made: «list of commit subjects the human authorized, or "none: the human has not asked to commit"».

## PROC-10 — red before green
Each task's "confirm they fail" and "prove … bites" steps were run and failed for the stated reason before the code or restore made them pass. Exceptions: «none».

## PRE-04 — unrelated changes preserved
`git status` in the main checkout still shows the human's own changes untouched (`pom.xml` devtools change, `docs/deploying-to-render.md`). No destructive git command and no bare `git stash` were used.

## PRE-05 — no cloud provisioning
Terraform ran only as `fmt`, `init -backend=false` and `validate` in Docker. `CiWorkflowTest.PRE05…` keeps workflows free of plan and apply.

## DATA-04 — derive rather than store
No derived copies exist in Phase 1 (`derivedCopies: []` in the purpose register). Only systems of record and the outbox are persisted.

## DATA-44 — analyst location not collected
Recorded as the `analyst_location` non-collection decision in `platform/data-dictionary/purpose-register.yaml`. Enforced by `PurposeRegisterIT.DATA30_DATA44_DOM05_NG11…`.

## ARCH-08 — smallest sufficient design
Two library modules, three runtimes and one checker (ADR-002). No Redis, vector store, GKE, workflow engine or agent framework (ADR-007).

## DEC-PLAN-FIXES — plan-time corrections
- Spring JDBC `JdbcClient` instead of JPA.
- `Unknown` only on source-derived times.
- Enforcement in `TraceabilityIT` (Failsafe).
- XML `implements` comments.
- `—` phase allowed only on DEFERRED/REJECTED rows.
- Java 17 `instanceof` instead of pattern switches.
```

- [ ] **Step 4: Check that no marker remains and the P rows are verified**

Run:

```bash
grep -n "«" docs/superpowers/evidence/*.md && echo "UNFILLED MARKERS" || echo "evidence complete"
./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1
python3 -c "import json;d=json.load(open('platform/target/traceability/matrix.json'));print([r['id'] for r in d['rows'] if r['phase'] in ('P0','P1','P1+') and r['state']!='verified' and r['status']!='DEFERRED' and r['status']!='REJECTED'])"
```

Expected: `evidence complete`, BUILD SUCCESS, and an empty list `[]`. If the list is not empty, each listed row still lacks a passing test, a code location, an ADR citation or an evidence mention. Fix that gap. Never edit the checker or a test to make it pass (PROC-04).

- [ ] **Step 5: Mark the verified rows IMPLEMENTED**

Run:

```bash
python3 - <<'EOF'
import json, re
spec_path = "docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md"
matrix = json.load(open("platform/target/traceability/matrix.json"))
verified = {r["id"] for r in matrix["rows"]
            if r["phase"] in ("P0", "P1", "P1+") and r["state"] == "verified" and r["status"] == "PLANNED"}
lines = open(spec_path, encoding="utf-8").read().split("\n")
changed = []
for i, line in enumerate(lines):
    m = re.match(r"^\| ([A-Z]+-[A-Z0-9-]+) \|", line)
    if m and m.group(1) in verified and line.endswith("| PLANNED |"):
        lines[i] = line[: -len("| PLANNED |")] + "| IMPLEMENTED |"
        changed.append(m.group(1))
open(spec_path, "w", encoding="utf-8").write("\n".join(lines))
print(len(changed), "rows marked IMPLEMENTED")
print(sorted(set(verified) - set(changed)))
EOF
git diff --stat -- docs/superpowers/specs/
```

Expected: the count equals the number of verified P0/P1/P1+ `PLANNED` rows, and the second list is `[]`. `git diff` shows only the spec file, with only `PLANNED` changed to `IMPLEMENTED` on those rows.

- [ ] **Step 6: Run the gate**

Run:

```bash
./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1 -Dcomply.gate=true
mvn -B verify
docker run --rm -v "$PWD:/repo" -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --exit-code 1
```

Expected:
- The platform gate build reports BUILD SUCCESS with no `gate:` or `rule 6:` errors.
- The prototype build reports `Tests run: 23, Failures: 0`.
- gitleaks reports `no leaks found`.

If the gate fails, do not mark rows back to PLANNED to get green. Report the failing rows to the human.

- [ ] **Step 7: STOP for Phase 1 approval**

Report to the human. Include:
- The gate result and the test counts.
- The matrix path `platform/target/traceability/matrix.md`.
- The evidence files.
- Any deviation recorded under PROC-01 or PROC-04.
- The open human-owned actions: credential rotation and history-purge decision (DEC-CRED); the `NVD_API_KEY` secret; whether and how to commit (DEC-COMMIT).

Do not start Phase 2 planning until the human explicitly approves Phase 1 (PROC-08). Commit the evidence and spec status changes only if the human asks:

```bash
git add docs/superpowers/evidence docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Record Phase 1 evidence and mark verified requirements implemented"
```
