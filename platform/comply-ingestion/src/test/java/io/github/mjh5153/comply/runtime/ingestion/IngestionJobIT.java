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
import io.github.mjh5153.comply.adapters.normalize.Fixtures;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.yaml.snakeyaml.Yaml;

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
        fixture = new IngestionFixture(upstreams);
        UpstreamStubs.stubAll(upstreams.wireMock(), fixture.trailingWhitespace());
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

    static final Map<String, String> GOLDENS = Map.of("catalog", "golden/nist-catalog-excerpt.json",
            "part-160", "golden/hipaa-part-160.json", "part-162", "golden/hipaa-part-162.json",
            "part-164", "golden/hipaa-part-164.json");
    static final Set<String> TEXT_FIELDS = Set.of("title", "prose", "heading", "text");
    static final Set<String> SPAN_KEYS = Set.of("source_id", "status", "request_key", "artifact_hash", "parser_id",
            "parser_version", "failure_reason", "unit_count", "error_type", "outcome", "error");

    /** The successful run, its draft and its units for each stored artifact of a source, by request key. */
    List<Map<String, Object>> drafts(SourceId source) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select c.request_key, r.run_id, r.unit_count, r.edition_note, r.canonical_schema_version,"
                        + " d.state, (select count(*) from comply.normalized_unit u where u.run_id = r.run_id) units"
                        + " from comply.source_check c"
                        + " join comply.normalization_run r on r.content_hash = c.sha256 and r.status = 'SUCCEEDED'"
                        + " join comply.catalog_draft d on d.run_id = r.run_id"
                        + " where c.source_id = ? and c.outcome = 'CHANGED_STORED' order by c.request_key")
                .param(source.value()).query().listOfRows();
    }

    List<String> locators(Object runId) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select locator from comply.normalized_unit where run_id = ?").param(runId)
                .query(String.class).list();
    }

    /** Runs, units and drafts for every artifact this test's sources stored. */
    Map<String, Object> normalizationRowCounts() {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select (select count(*) from comply.normalization_run r where r.content_hash in (select sha256"
                        + "   from comply.source_check where source_id in (?, ?))) runs,"
                        + " (select count(*) from comply.normalized_unit u join comply.normalization_run r using"
                        + "   (run_id) where r.content_hash in (select sha256 from comply.source_check"
                        + "   where source_id in (?, ?))) units,"
                        + " (select count(*) from comply.catalog_draft d join comply.normalization_run r using"
                        + "   (run_id) where r.content_hash in (select sha256 from comply.source_check"
                        + "   where source_id in (?, ?))) drafts")
                .params(fixture.nist().value(), fixture.ecfr().value(), fixture.nist().value(),
                        fixture.ecfr().value(), fixture.nist().value(), fixture.ecfr().value())
                .query().singleRow();
    }

    /** Every title, prose, heading and text value of 16 or more characters in the goldens: document content. */
    static List<String> contentMarkers() {
        List<String> markers = new ArrayList<>();
        for (String golden : GOLDENS.values()) {
            for (JsonNode unit : Fixtures.json(golden).path("units")) {
                collectText(unit.path("body"), markers);
            }
        }
        assertThat(markers).as("content markers from the goldens").hasSizeGreaterThan(20);
        return markers;
    }

    private static void collectText(JsonNode node, List<String> markers) {
        if (node.isArray()) {
            node.forEach(element -> collectText(element, markers));
            return;
        }
        node.fields().forEachRemaining(field -> {
            JsonNode value = field.getValue();
            if (value.isTextual() && TEXT_FIELDS.contains(field.getKey()) && value.asText().length() >= 16) {
                markers.add(value.asText());
            } else if (value.isContainerNode()) {
                collectText(value, markers);
            }
        });
    }

    @SuppressWarnings("unchecked")
    static Set<String> registerLogAttributes() throws Exception {
        Map<String, Object> register = new Yaml().load(
                Files.readString(Path.of("..", "data-dictionary", "purpose-register.yaml")));
        return Set.copyOf((List<String>) register.get("logAttributes"));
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

    /**
     * ING-14, AC-04: one run fetches, stores and normalizes. It ends with a DRAFT_PARSED draft for the NIST catalog
     * and for each HIPAA part, holding exactly the golden units; every eCFR run carries the edition note.
     */
    @Test
    @Tag("ING-14")
    @Tag("AC-04")
    void ING14_AC04_aRunEndsWithAParsedDraftForTheNistCatalogAndEachHipaaPart(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        List<Map<String, Object>> drafts = new ArrayList<>(drafts(fixture.nist()));
        drafts.addAll(drafts(fixture.ecfr()));
        assertThat(drafts).extracting(row -> row.get("request_key"))
                .containsExactly("catalog", "part-160", "part-162", "part-164");
        for (Map<String, Object> row : drafts) {
            JsonNode golden = Fixtures.json(GOLDENS.get((String) row.get("request_key")));
            assertThat(row).containsEntry("state", "DRAFT_PARSED")
                    .containsEntry("canonical_schema_version", "canonical/1");
            assertThat(((Number) row.get("unit_count")).intValue()).isEqualTo(golden.path("run").path("unitCount")
                    .asInt());
            assertThat(((Number) row.get("units")).intValue()).isEqualTo(golden.path("run").path("unitCount")
                    .asInt());
            assertThat(row.get("edition_note")).isEqualTo(golden.path("run").path("editionNote").isNull() ? null
                    : golden.path("run").path("editionNote").asText());
            List<String> expected = new ArrayList<>();
            golden.path("units").forEach(unit -> expected.add(unit.path("locator").asText()));
            assertThat(locators(row.get("run_id"))).containsExactlyInAnyOrderElementsOf(expected);
        }
        assertThat(drafts.subList(1, 4)).allSatisfy(row -> assertThat(row)
                .containsEntry("edition_note", "eCFR editorial compilation; not the official legal edition"));
        assertThat(events(output, from, "normalization_result")).hasSize(4)
                .allSatisfy(event -> assertThat(event.path("status").asText()).isEqualTo("SUCCEEDED"));
    }

    /**
     * INV-11, REL-07: the next day's run finds the same artifacts, reuses every normalization and writes no run,
     * unit or draft row.
     */
    @Test
    @Tag("INV-11")
    @Tag("REL-07")
    void INV11_REL07_aRerunReusesEveryNormalizedArtifactAndWritesNoRows(CapturedOutput output) throws Exception {
        assertThat(runJob()).isZero();
        Map<String, Object> before = normalizationRowCounts();
        assertThat(((Number) before.get("drafts")).intValue()).isEqualTo(4);

        fixture.nextDay();
        int from = output.getOut().length();
        assertThat(runJob()).isZero();

        assertThat(normalizationRowCounts()).isEqualTo(before);
        assertThat(events(output, from, "normalization_result")).hasSize(4).allSatisfy(event -> {
            assertThat(event.path("status").asText()).isEqualTo("REUSED");
            assertThat(event.path("unit_count").asInt()).isZero();
        });
    }

    /**
     * OBS-07, OBS-29: each artifact gets one comply.normalize span and each check one comply.source.check span,
     * with allow-listed keys only. The OBS-07 meters count runs and units per source. No document text appears in
     * any span attribute or meter tag.
     */
    @Test
    @Tag("OBS-07")
    @Tag("OBS-29")
    void OBS07_OBS29_artifactsAndChecksAreTracedAndMeasuredWithAllowListedKeysAndNoContent() throws Exception {
        ConfigurableApplicationContext context = job(ingestion).run();
        MeterRegistry meters = context.getBean(MeterRegistry.class);
        String nist = fixture.nist().value();
        String ecfr = fixture.ecfr().value();
        List<String> markers = contentMarkers();

        assertThat(meters.get("comply.normalization.runs").tags("source_id", nist, "status", "succeeded",
                "reason", "none").counter().count()).isEqualTo(1.0);
        assertThat(meters.get("comply.normalization.runs").tags("source_id", ecfr, "status", "succeeded",
                "reason", "none").counter().count()).isEqualTo(3.0);
        assertThat(meters.find("comply.normalization.units").tag("source_id", nist).counters().stream()
                .mapToDouble(Counter::count).sum())
                .isEqualTo(Fixtures.json(GOLDENS.get("catalog")).path("run").path("unitCount").asDouble());
        double hipaaUnits = 0;
        for (String part : List.of("part-160", "part-162", "part-164")) {
            hipaaUnits += Fixtures.json(GOLDENS.get(part)).path("run").path("unitCount").asDouble();
        }
        assertThat(meters.find("comply.normalization.units").tag("source_id", ecfr).counters().stream()
                .mapToDouble(Counter::count).sum()).isEqualTo(hipaaUnits);
        assertThat(meters.get("comply.normalization.duration").tag("source_id", ecfr).timer().count()).isEqualTo(3);
        List<String> tagValues = meters.getMeters().stream().map(Meter::getId)
                .flatMap(id -> id.getTags().stream()).map(tag -> tag.getValue()).toList();
        assertThat(String.join("\n", tagValues)).doesNotContain(markers.toArray(String[]::new));
        assertThat(SpringApplication.exit(context)).isZero();

        List<SpanData> spans = fixture.spans.spans();
        assertThat(spans).filteredOn(span -> span.getName().equals("comply.normalize")).hasSize(4)
                .allSatisfy(span -> {
                    assertThat(span.getAttributes().asMap().keySet()).extracting(AttributeKey::getKey)
                            .isSubsetOf(SPAN_KEYS);
                    assertThat(span.getAttributes().get(AttributeKey.stringKey("status"))).isEqualTo("succeeded");
                    assertThat(span.getAttributes().get(AttributeKey.stringKey("artifact_hash")))
                            .matches("sha256:[0-9a-f]{12}");
                })
                .extracting(span -> span.getAttributes().get(AttributeKey.stringKey("request_key")))
                .containsExactlyInAnyOrder("catalog", "part-160", "part-162", "part-164");
        assertThat(spans).filteredOn(span -> span.getName().equals("comply.source.check")).hasSize(4)
                .allSatisfy(span -> assertThat(span.getAttributes().asMap().keySet())
                        .extracting(AttributeKey::getKey).isSubsetOf(SPAN_KEYS));
        String attributes = spans.stream().map(span -> span.getAttributes().asMap().values().toString())
                .reduce("", String::concat);
        assertThat(attributes).doesNotContain(markers.toArray(String[]::new));
    }

    /**
     * OBS-07, OBS-03: one normalization_result line per artifact, whose every key is on the register's log
     * allow-list (DATA-21). The artifact hash is a 12-hex-digit prefix, and no document text reaches stdout.
     */
    @Test
    @Tag("OBS-07")
    @Tag("OBS-03")
    void OBS07_OBS03_eachArtifactLogsOneAllowListedNormalizationResultAndNoDocumentText(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();
        Set<String> allowed = registerLogAttributes();

        assertThat(runJob()).isZero();

        List<JsonNode> results = events(output, from, "normalization_result");
        assertThat(results).hasSize(4).allSatisfy(event -> {
            event.fieldNames().forEachRemaining(key -> assertThat(allowed).as("log key %s", key).contains(key));
            assertThat(event.path("level").asText()).isEqualTo("INFO");
            assertThat(event.path("artifact_hash").asText()).matches("sha256:[0-9a-f]{12}");
            assertThat(event.path("parser_id").asText()).isIn("oscal-catalog-json", "ecfr-full-xml");
            assertThat(event.path("parser_version").asInt()).isEqualTo(1);
            assertThat(event.path("unit_count").asInt()).isPositive();
            assertThat(event.path("duration_ms").asLong()).isNotNegative();
            assertThat(event.get("failure_reason") == null || event.get("failure_reason").isNull()).isTrue();
        });
        assertThat(output.getOut().substring(from)).doesNotContain(contentMarkers().toArray(String[]::new));
    }

    /**
     * DEC-ACK: a catalog that fails its schema gets a FAILED run with its fixed reason and no draft. The other
     * artifacts still normalize, and the job exits 0, because a draft has its own run status.
     */
    @Test
    @Tag("DEC-ACK")
    void DECACK_aFailedNormalizationIsRecordedAndTheJobStillExitsZero(CapturedOutput output) throws Exception {
        nistReplies(nistBody());
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        assertThat(JdbcClient.create(ingestion.dataSource())
                .sql("select status, failure_reason, unit_count from comply.normalization_run where source_id = ?")
                .param(fixture.nist().value()).query().listOfRows()).singleElement().satisfies(row -> assertThat(row)
                        .containsEntry("status", "FAILED").containsEntry("failure_reason", "SCHEMA_INVALID")
                        .containsEntry("unit_count", 0));
        assertThat(drafts(fixture.nist())).isEmpty();
        assertThat(drafts(fixture.ecfr())).hasSize(3);
        assertThat(events(output, from, "normalization_result"))
                .filteredOn(event -> event.path("source_id").asText().equals(fixture.nist().value()))
                .singleElement().satisfies(event -> {
                    assertThat(event.path("level").asText()).isEqualTo("WARN");
                    assertThat(event.path("status").asText()).isEqualTo("FAILED");
                    assertThat(event.path("failure_reason").asText()).isEqualTo("SCHEMA_INVALID");
                });
    }

    /**
     * DEC-ACK: when the normalization tables cannot be reached, each artifact is logged as unrecorded with its
     * error type only. Nothing is written, and the job still exits 0: its checks were all recorded.
     */
    @Test
    @Tag("DEC-ACK")
    void DECACK_anUnrecordedNormalizationIsLoggedAndTheJobStillExitsZero(CapturedOutput output) throws Exception {
        fixture.failNormalizations.set(true);
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        assertThat(normalizationRowCounts()).containsEntry("runs", 0L).containsEntry("drafts", 0L);
        assertThat(events(output, from, "normalization_unrecorded")).hasSize(4).allSatisfy(event -> {
            assertThat(event.path("level").asText()).isEqualTo("ERROR");
            assertThat(event.path("error_type").asText()).isEqualTo("DataAccessResourceFailureException");
        });
        assertThat(events(output, from, "normalization_result")).isEmpty();
        assertThat(events(output, from, "ingestion_run_completed")).hasSize(1);
    }

    /**
     * ING-14, DEC-ACK: an Error thrown while normalizing (an OutOfMemoryError on a large artifact) is contained by
     * the runner. Every source check was recorded, so the job exits 0, and the failure is logged by type only.
     */
    @Test
    @Tag("ING-14")
    @Tag("DEC-ACK")
    void ING14_DECACK_anErrorDuringNormalizationIsLoggedByTypeAndTheJobStillExitsZero(CapturedOutput output)
            throws Exception {
        fixture.normalizationError.set(new OutOfMemoryError("remote text that must never be logged"));
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        assertThat(events(output, from, "normalization_run_failed")).singleElement().satisfies(event -> {
            assertThat(event.path("level").asText()).isEqualTo("ERROR");
            assertThat(event.path("error_type").asText()).isEqualTo("OutOfMemoryError");
        });
        assertThat(output.getOut().substring(from)).doesNotContain("remote text that must never be logged");
        assertThat(events(output, from, "ingestion_run_completed")).hasSize(1);
    }

    /**
     * OBS-29: without OTEL_EXPORTER_OTLP_ENDPOINT nothing leaves the process (no OTLP exporter, an in-memory
     * registry). The spans recorded during the run are flushed when the job closes, before it exits.
     */
    @Test
    @Tag("OBS-29")
    void OBS29_withoutAnEndpointNothingIsExportedAndTheJobFlushesItsSpansAtShutdown() {
        ConfigurableApplicationContext context = job(ingestion).run();

        assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).isEmpty();
        assertThat(context.getBean(MeterRegistry.class)).isInstanceOf(SimpleMeterRegistry.class);
        assertThat(fixture.spans.isShutDown()).isFalse();

        assertThat(SpringApplication.exit(context)).isZero();

        assertThat(fixture.spans.isShutDown()).as("the batch processor shut down, after its final flush").isTrue();
        assertThat(fixture.spans.spans()).extracting(SpanData::getName)
                .contains("comply.normalize", "comply.source.check");
    }
}
