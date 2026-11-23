package io.github.mjh5153.comply.runtime.ingestion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(OutputCaptureExtension.class)
class IngestionJobIT {

    static final ObjectMapper JSON = new ObjectMapper();
    static TlsUpstreams upstreams;
    IngestionFixture fixture;
    Login ingestion;

    @BeforeAll
    static void startUpstreams() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stopUpstreams() {
        upstreams.close();
    }

    @BeforeEach
    void freshFixture() {
        upstreams.reset();
        UpstreamStubs.stubAll(upstreams.wireMock());
        fixture = new IngestionFixture(upstreams);
        IngestionTestBeans.use(fixture);
        ingestion = PostgresTestDatabase.get().loginAs("ingestion_rw");
    }

    /** Every path under the module directory (recursively), except build output under target/. */
    static List<Path> workingDirectory() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path target = root.resolve("target");
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(path -> !path.startsWith(target)).sorted().toList();
        }
    }

    /**
     * The job as Cloud Run starts it: connection settings arrive as configuration, here as the ingestion_rw login.
     * IngestionTestBeans keeps it off live hosts and off Google Cloud (TEST-16, PRE-06).
     */
    static SpringApplicationBuilder job(Login login) {
        return new SpringApplicationBuilder(ComplyIngestionApplication.class, IngestionTestBeans.class)
                .properties("COMPLY_DB_URL=" + login.url(), "COMPLY_DB_USER=" + login.username(),
                        "COMPLY_DB_PASSWORD=" + login.password());
    }

    /** Runs the job to the end and returns its exit status. */
    int runJob(String... args) {
        return SpringApplication.exit(job(ingestion).run(args));
    }

    List<Map<String, Object>> rows(SourceId source) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select request_key, scheduled_date, outcome, failure_class, attempts, http_status"
                        + " from comply.source_check where source_id = ? order by scheduled_date, request_key")
                .param(source.value()).query().listOfRows();
    }

    List<Map<String, Object>> validators(SourceId source) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select outcome, etag, last_modified from comply.source_check where source_id = ?"
                        + " order by scheduled_date")
                .param(source.value()).query().listOfRows();
    }

    void nistReplies(ResponseDefinitionBuilder reply) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(UpstreamStubs.NIST_PATH)).atPriority(1).willReturn(reply));
    }

    static ResponseDefinitionBuilder nistBody() {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody("{\"catalog\":{}}");
    }

    void assertNoValidatorsSentToNist() {
        assertThat(upstreams.wireMock().findAll(getRequestedFor(urlPathEqualTo(UpstreamStubs.NIST_PATH))))
                .isNotEmpty().allSatisfy(request -> {
                    assertThat(request.containsHeader("If-None-Match")).isFalse();
                    assertThat(request.containsHeader("If-Modified-Since")).isFalse();
                });
    }

    void assertNistRecordedWithoutValidators() {
        assertThat(runJob()).as("the job records a row and exits 0").isZero();
        assertThat(validators(fixture.nist())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "CHANGED_STORED").containsEntry("etag", null)
                .containsEntry("last_modified", null));
        assertThat(rows(fixture.ecfr())).hasSize(3);
        fixture.nextDay();
        upstreams.wireMock().resetRequests();
        assertThat(runJob()).isZero();
        assertThat(validators(fixture.nist())).hasSize(2);
        assertNoValidatorsSentToNist();
    }

    static List<JsonNode> events(CapturedOutput output, int from, String event) throws Exception {
        List<JsonNode> found = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                JsonNode json = JSON.readTree(line);
                if (event.equals(json.path("event").asText())) {
                    found.add(json);
                }
            }
        }
        return found;
    }

    @Test
    @Tag("TF-06")
    @Tag("TF-11")
    @Tag("OBS-01")
    void TF06_TF11_OBS01_ingestionJobRunsToCompletionWithJsonStdoutLogsAndNoLocalState(CapturedOutput output)
            throws Exception {
        List<Path> before = workingDirectory();
        int from = output.getOut().length();
        int errFrom = output.getErr().length();

        ConfigurableApplicationContext context = job(ingestion).run();
        int exitCode = SpringApplication.exit(context);

        assertThat(exitCode).isZero();
        assertThat(context).isNotInstanceOf(WebServerApplicationContext.class);
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        assertThat(lines).isNotEmpty()
                .allSatisfy(line -> assertThat(line.has("@timestamp") && line.has("level")).isTrue())
                .anySatisfy(line -> assertThat(line.path("event").asText()).isEqualTo("ingestion_run_completed"));
        assertThat(output.getErr().substring(errFrom)).isBlank();
        assertThat(workingDirectory()).as("job must not write local files").isEqualTo(before);
    }

    /**
     * A job whose backing service is unreachable or rejects its credentials must fail, never exit 0 or fall back to
     * local state: the only durable state is the database (TF-06). execute(...) is the body of main(...) minus
     * System.exit, so the exit status Cloud Run would see is asserted without terminating the test JVM.
     */
    @Test
    @Tag("TF-06")
    void TF06_aJobThatCannotReachItsDatabaseExitsNonZeroInsteadOfCompleting(CapturedOutput output) throws Exception {
        Login good = ingestion;
        List<Path> before = workingDirectory();
        int success = ComplyIngestionApplication.execute(List.of(IngestionTestBeans.class),
                "--COMPLY_DB_URL=" + good.url(), "--COMPLY_DB_USER=" + good.username(),
                "--COMPLY_DB_PASSWORD=" + good.password());
        int badCredentials = ComplyIngestionApplication.execute(List.of(IngestionTestBeans.class),
                "--COMPLY_DB_URL=" + good.url(), "--COMPLY_DB_USER=" + good.username(),
                "--COMPLY_DB_PASSWORD=wrong-" + good.password());
        int unreachable = ComplyIngestionApplication.execute(List.of(IngestionTestBeans.class),
                "--COMPLY_DB_URL=jdbc:postgresql://127.0.0.1:1/none", "--COMPLY_DB_USER=" + good.username(),
                "--COMPLY_DB_PASSWORD=" + good.password());

        assertThat(success).as("control: the same entry point succeeds with valid credentials").isZero();
        assertThat(badCredentials).isNotZero();
        assertThat(unreachable).isNotZero();
        // Exactly one completion event: the two failed runs never reported completion.
        assertThat(output.getOut().split("ingestion_run_completed", -1).length - 1).isEqualTo(1);
        assertThat(workingDirectory()).isEqualTo(before);
    }

    @Test
    @Tag("SEC-03")
    void SEC03_theIngestionSessionIsNeitherSuperuserNorBypassRlsAndIsAnIngestionRwMember() {
        try (ConfigurableApplicationContext context = job(ingestion).run()) {
            JdbcClient jdbc = JdbcClient.create(context.getBean(DataSource.class));

            Map<String, Object> role = jdbc.sql("select rolsuper, rolbypassrls,"
                    + " pg_has_role(current_user, 'ingestion_rw', 'member') as ingestion_rw"
                    + " from pg_roles where rolname = current_user").query().singleRow();

            assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false)
                    .containsEntry("ingestion_rw", true);
        }
    }

    @Test
    @Tag("TF-08")
    void TF08_theIngestionConnectionPoolIsBoundedAtTwoOnTheLiveDataSource() throws Exception {
        try (ConfigurableApplicationContext context = job(ingestion).run()) {
            HikariDataSource hikari = context.getBean(DataSource.class).unwrap(HikariDataSource.class);

            assertThat(context.getEnvironment().getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class))
                    .isEqualTo(2);
            assertThat(hikari.getMaximumPoolSize()).isEqualTo(2);
            assertThat(hikari.getConnectionTimeout()).isEqualTo(3000);
        }
    }

    /** REL-08: a manifest that could not be written leaves a FAILED row, and the next run completes the pair. */
    @Test
    @Tag("REL-08")
    void REL08_aFailedManifestWriteIsRecordedAsFailedAndTheNextRunStoresTheManifest() {
        fixture.store.failManifestWrites(true);
        assertThat(runJob()).as("FAILED rows are recorded outcomes, so the run itself succeeds (DEC-ACK)").isZero();
        assertThat(rows(fixture.ecfr())).hasSize(3).allSatisfy(row -> assertThat(row)
                .containsEntry("outcome", "FAILED").containsEntry("failure_class", "STORAGE_ERROR"));
        assertThat(rows(fixture.nist())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "FAILED").containsEntry("failure_class", "STORAGE_ERROR"));
        assertThat(fixture.store.objectNames()).noneMatch(name -> name.endsWith("manifest.json"));

        fixture.store.failManifestWrites(false);
        fixture.nextDay();
        assertThat(runJob()).isZero();

        assertThat(rows(fixture.ecfr()).subList(3, 6))
                .allSatisfy(row -> assertThat(row).containsEntry("outcome", "CHANGED_STORED"));
        assertThat(rows(fixture.nist()).get(1)).containsEntry("outcome", "CHANGED_STORED");
        assertThat(fixture.store.objectNames().stream().filter(name -> name.endsWith("manifest.json"))).hasSize(4);
        assertThat(fixture.store.objectNames().stream().filter(name -> name.endsWith("/artifact"))).hasSize(4);
    }

    /** FR-02: an unchanged eCFR amendment date means the full XML is not downloaded again. */
    @Test
    @Tag("FR-02")
    void FR02_anUnchangedAmendmentDateSkipsTheEcfrContentDownload() {
        assertThat(runJob()).isZero();
        assertThat(UpstreamStubs.contentRequests(upstreams.wireMock())).isEqualTo(3);

        fixture.nextDay();
        assertThat(runJob()).isZero();

        assertThat(UpstreamStubs.contentRequests(upstreams.wireMock())).as("no second download").isEqualTo(3);
        assertThat(rows(fixture.ecfr()).subList(3, 6)).allSatisfy(row -> assertThat(row)
                .containsEntry("outcome", "UNCHANGED").containsEntry("attempts", 0));
    }

    /** ING-04: one row per request per scheduled date; a same-day rerun asks nothing; the next date checks again. */
    @Test
    @Tag("ING-04")
    void ING04_eachRequestIsCheckedOncePerScheduledDate() {
        assertThat(runJob()).isZero();
        int requestsAfterFirstRun = upstreams.wireMock().getAllServeEvents().size();
        assertThat(rows(fixture.ecfr())).hasSize(3);
        assertThat(rows(fixture.nist())).hasSize(1);

        assertThat(runJob()).isZero();
        assertThat(upstreams.wireMock().getAllServeEvents()).as("same-day rerun").hasSize(requestsAfterFirstRun);
        assertThat(rows(fixture.ecfr()).size() + rows(fixture.nist()).size()).isEqualTo(4);

        fixture.nextDay();
        assertThat(runJob()).isZero();
        assertThat(rows(fixture.ecfr()).size() + rows(fixture.nist()).size()).isEqualTo(8);
        assertThat(rows(fixture.nist()).get(1).get("scheduled_date").toString())
                .isEqualTo(fixture.day().toString());
    }

    /**
     * REL-01, ARCH-12: retries and overlapping executions converge on one row per request. Two jobs started together
     * share the database; the advisory lock and the unique key leave exactly one recorded outcome per request, and
     * neither job reports a failure for what the other one did.
     */
    @Test
    @Tag("REL-01")
    @Tag("ARCH-12")
    void REL01_ARCH12_retriedAndOverlappingRunsConvergeOnOneRowPerRequest() throws Exception {
        fixture.failRecordsFor.add(fixture.nist());
        assertThat(runJob()).as("an unrecorded outcome fails the run, so Cloud Run retries it").isEqualTo(1);
        fixture.failRecordsFor.clear();
        assertThat(runJob()).as("the retry").isZero();
        assertThat(rows(fixture.nist())).hasSize(1);
        assertThat(rows(fixture.ecfr())).hasSize(3);

        fixture.nextDay();
        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(this::runJob);
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(this::runJob);

        assertThat(first.get()).isZero();
        assertThat(second.get()).isZero();
        assertThat(rows(fixture.nist())).hasSize(2);
        assertThat(rows(fixture.ecfr())).hasSize(6);
    }

    /**
     * DEC-ACK: FAILED is a recorded outcome, but an outcome that could not be recorded at all fails the run (exit 1),
     * names the check, and leaves the other sources recorded. The rerun completes.
     */
    @Test
    @Tag("DEC-ACK")
    void DECACK_anUnrecordedOutcomeFailsTheRunAndTheRerunCompletesIt(CapturedOutput output) throws Exception {
        fixture.failRecordsFor.add(fixture.ecfr());
        int from = output.getOut().length();

        assertThat(runJob()).isEqualTo(1);

        assertThat(events(output, from, "ingestion_run_incomplete")).hasSize(1);
        assertThat(events(output, from, "ingestion_run_completed")).isEmpty();
        // Human decision 2026-11-23, "Record FAILED, continue": each request fails alone, so the source's later
        // requests are tried too (and here also cannot be recorded) instead of being skipped after the first.
        assertThat(events(output, from, "source_check_unrecorded")).extracting(event -> event.path("check").asText())
                .containsExactlyInAnyOrder(fixture.ecfr().value() + "/part-160", fixture.ecfr().value() + "/part-162",
                        fixture.ecfr().value() + "/part-164");
        assertThat(rows(fixture.nist())).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("outcome", "CHANGED_STORED"));
        assertThat(rows(fixture.ecfr())).isEmpty();

        fixture.failRecordsFor.clear();
        int rerun = output.getOut().length();
        assertThat(runJob()).isZero();
        assertThat(events(output, rerun, "ingestion_run_completed")).hasSize(1);
        assertThat(rows(fixture.ecfr())).hasSize(3);
        assertThat(rows(fixture.nist())).hasSize(1);
    }

    @Test
    @Tag("ING-16")
    void ING16_anEtagOfFiveHundredAndThirteenCharactersIsDroppedAndTheRunRecordsARowAndExitsZero() {
        nistReplies(nistBody().withHeader("ETag", "\"" + "a".repeat(511) + "\""));

        assertNistRecordedWithoutValidators();
    }

    @Test
    @Tag("ING-16")
    void ING16_aNonAsciiEtagIsDroppedAndTheRunRecordsARowAndExitsZero() {
        nistReplies(nistBody().withHeader("ETag", "\"caf\u00e9\""));

        assertNistRecordedWithoutValidators();
    }

    @Test
    @Tag("ING-16")
    void ING16_aControlCharacterInLastModifiedIsDroppedAndTheRunRecordsARowAndExitsZero() {
        nistReplies(nistBody().withHeader("Last-Modified", "Fri, 20 Nov 2026 00:00:00\u0007 GMT"));

        assertNistRecordedWithoutValidators();
    }

    @Test
    @Tag("ING-16")
    void ING16_aPreviouslyStoredBadValidatorIsNotSentAndTheRunRecordsARowAndExitsZero() {
        String requestKey = fixture.registry.enabled().stream().filter(s -> s.sourceId().equals(fixture.nist()))
                .findFirst().orElseThrow().requests().get(0).key();
        ContentHash older = ContentHash.of("older".getBytes(StandardCharsets.UTF_8));
        JdbcClient.create(ingestion.dataSource()).sql("""
                insert into comply.source_check (id, source_id, request_key, scheduled_date, request_uri, outcome,
                  sha256, bytes, http_status, etag, last_modified, attempts, registry_hash, retrieved_at, started_at,
                  finished_at)
                values (?, ?, ?, ?, 'https://raw.githubusercontent.com/older', 'CHANGED_STORED',
                  cast(? as comply.content_hash), 5, 200, ?, ?, 1, cast(? as comply.content_hash), now(), now(),
                  now())""")
                .params(UUID.randomUUID(), fixture.nist().value(), requestKey, fixture.day().minusDays(1),
                        older.value(), "\"caf\ufffd\"", "bad\u0001date", older.value())
                .update();

        assertThat(runJob()).as("the job records a row and exits 0").isZero();

        assertNoValidatorsSentToNist();
        assertThat(validators(fixture.nist())).last().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "CHANGED_STORED"));
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_anOutOfRangeStatusForOnePartIsRecordedFailedAndTheOtherPartsStillRun() {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(UpstreamStubs.VERSIONS_PATH))
                .withQueryParam("part", equalTo("160")).atPriority(1).willReturn(aResponse().withStatus(999)));

        assertThat(runJob()).as("an unexpected upstream answer is a recorded outcome, so the run succeeds").isZero();

        assertThat(rows(fixture.ecfr())).hasSize(3);
        assertThat(rows(fixture.ecfr()).get(0)).containsEntry("request_key", "part-160")
                .containsEntry("outcome", "FAILED").containsEntry("failure_class", "UPSTREAM_ERROR");
        assertThat(rows(fixture.ecfr()).subList(1, 3)).allSatisfy(row -> assertThat(row)
                .containsEntry("outcome", "CHANGED_STORED"));
        assertThat(rows(fixture.nist())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "CHANGED_STORED"));
    }

    /**
     * AC-01: a run fetches only what the registry names, from the registry hosts, at the registry rate, with the
     * project User-Agent and conditional requests, and is idempotent for its date. Arguments cannot add a URL.
     */
    @Test
    @Tag("AC-01")
    void AC01_aRunFetchesOnlyRegistryRequestsPolitelyAndIdempotently() {
        assertThat(runJob("--url=https://example.org/")).isZero();

        assertThat(upstreams.lookups()).isNotEmpty().allSatisfy(host -> assertThat(host)
                .isIn("raw.githubusercontent.com", "www.ecfr.gov"));
        assertThat(upstreams.connections()).isNotEmpty().allSatisfy((InetSocketAddress address) -> {
            assertThat(address.getAddress().getHostAddress()).isEqualTo(TlsUpstreams.TEST_ADDRESS);
            assertThat(address.getPort()).isEqualTo(443);
        });
        List<LoggedRequest> requests = upstreams.wireMock().getAllServeEvents().stream()
                .map(event -> event.getRequest()).toList();
        assertThat(requests).hasSize(7).allSatisfy(request -> {
            assertThat(request.getUrl()).matches(url -> url.startsWith("/usnistgov/oscal-content/v1.6.0/")
                    || url.startsWith("/api/versioner/v1/"), "on the registry allow list");
            assertThat(request.getHeader("User-Agent")).startsWith("ComplyIngestion/")
                    .endsWith("(+https://github.com/mjh5153/comply-api-blueprint)");
        });
        assertThat(fixture.sleeps).as("six eCFR requests at 6 per minute: five waits of 10 s")
                .containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(10),
                        Duration.ofSeconds(10), Duration.ofSeconds(10));

        assertThat(runJob()).isZero();
        assertThat(upstreams.wireMock().getAllServeEvents()).as("same-day rerun is a no-op").hasSize(7);

        fixture.nextDay();
        assertThat(runJob()).isZero();
        assertThat(upstreams.wireMock().getAllServeEvents().stream().map(event -> event.getRequest())
                .filter(request -> request.getUrl().startsWith(UpstreamStubs.NIST_PATH))
                .map(request -> request.getHeader("If-None-Match")))
                .as("day 1 unconditional, day 2 conditional").containsExactlyInAnyOrder(null, UpstreamStubs.NIST_ETAG);
        assertThat(rows(fixture.nist()).get(1)).containsEntry("outcome", "UNCHANGED").containsEntry("http_status", 304);
    }

    /**
     * OBS-04, OBS-05, OBS-06: per-source check counts by outcome, a last-success gauge only for sources that
     * succeeded, fetch bytes, duration, retries and rate-limited waits; the log carries failures and staleness.
     */
    @Test
    @Tag("OBS-04")
    @Tag("OBS-05")
    @Tag("OBS-06")
    void OBS04_OBS05_OBS06_checksAndFetchesAreMeasuredPerSource(CapturedOutput output) throws Exception {
        UpstreamStubs.nistUnavailable(upstreams.wireMock());
        int from = output.getOut().length();

        ConfigurableApplicationContext context = job(ingestion).run();
        MeterRegistry meters = context.getBean(MeterRegistry.class);
        String nist = fixture.nist().value();
        String ecfr = fixture.ecfr().value();

        assertThat(meters.get("comply.source.checks").tags("source_id", nist, "outcome", "failed").counter().count())
                .isEqualTo(1.0);
        assertThat(meters.get("comply.fetch.retries").tag("source_id", nist).counter().count()).isEqualTo(2.0);
        assertThat(meters.find("comply.source.last.success.timestamp").tag("source_id", nist).gauge()).isNull();
        assertThat(meters.get("comply.source.checks").tags("source_id", ecfr, "outcome", "changed_stored")
                .counter().count()).isEqualTo(3.0);
        assertThat(meters.get("comply.source.last.success.timestamp").tag("source_id", ecfr).gauge().value())
                .isGreaterThanOrEqualTo(IngestionFixture.START.getEpochSecond());
        assertThat(meters.get("comply.fetch.bytes").tag("source_id", ecfr).counter().count()).isPositive();
        assertThat(meters.get("comply.fetch.duration").tag("source_id", ecfr).timer().count()).isEqualTo(3);
        assertThat(meters.get("comply.fetch.rate.limited").tag("source_id", ecfr).counter().count()).isEqualTo(5.0);
        assertThat(SpringApplication.exit(context)).as("FAILED is a recorded outcome").isZero();

        assertThat(events(output, from, "source_check_recorded"))
                .filteredOn(event -> event.path("source_id").asText().equals(nist)).singleElement()
                .satisfies(event -> {
                    assertThat(event.path("level").asText()).isEqualTo("WARN");
                    assertThat(event.path("outcome").asText()).isEqualTo("FAILED");
                    assertThat(event.path("failure_class").asText()).isEqualTo("TRANSIENT");
                    assertThat(event.path("http_status").asInt()).isEqualTo(503);
                    assertThat(event.path("consecutive_failures").asInt()).isEqualTo(1);
                    assertThat(event.path("stale").asBoolean()).isTrue();
                });
    }

    /**
     * OBS-28, OBS-03: a check rejected by policy (here a redirect off the allow list) is logged as a security event
     * that names the check but never the remote-controlled URL, redirect target or failure detail.
     */
    @Test
    @Tag("OBS-28")
    @Tag("OBS-03")
    void OBS28_OBS03_aPolicyRejectedCheckIsLoggedAsASecurityEventWithoutAnyRemoteControlledText(
            CapturedOutput output) throws Exception {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(UpstreamStubs.NIST_PATH)).atPriority(1)
                .willReturn(aResponse().withStatus(302).withHeader("Location", "https://evil.example/leak-token-4711")));
        int from = output.getOut().length();

        assertThat(runJob()).as("POLICY_REJECTED is a recorded outcome").isZero();

        String nist = fixture.nist().value();
        assertThat(rows(fixture.nist())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "FAILED").containsEntry("failure_class", "POLICY_REJECTED"));
        assertThat(events(output, from, "fetch_policy_rejected")).singleElement().satisfies(event -> {
            assertThat(event.path("level").asText()).isEqualTo("WARN");
            assertThat(event.path("security").asBoolean()).isTrue();
            assertThat(event.path("source_id").asText()).isEqualTo(nist);
            assertThat(event.path("request_key").asText()).isEqualTo("catalog");
            assertThat(event.path("scheduled_date").asText()).isEqualTo(fixture.day().toString());
        });
        assertThat(events(output, from, "fetch_policy_rejected").toString() + events(output, from,
                "source_check_recorded")).doesNotContain("evil.example").doesNotContain("leak-token-4711")
                .doesNotContain("Location");
        assertThat(upstreams.lookups()).as("the rejected target was never resolved").doesNotContain("evil.example");
    }
}
