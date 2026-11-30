package io.github.mjh5153.comply.runtime.worker.load;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.DistributionSummary;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The local load harness (DEC-LOAD-HARNESS): the API and the worker in one JVM over one PostgreSQL container, the model
 * stubbed, Pub/Sub replaced by an in-process bridge. Runs the 3 x 3 matrix and a cached-retrieval pass and writes the
 * report given as the only argument. Not a JUnit test; run by hand through the comply-load profile.
 */
@Implements({"TEST-10", "NFR-02", "NFR-03", "NFR-09", "DEC-LOAD-HARNESS"})
public final class LoadHarness {
    static final int SCANS_PER_CELL = 24;
    static final int[] CONCURRENCY = {1, 10, 25};
    static final Duration SCAN_TIMEOUT = Duration.ofSeconds(120);
    private static final int CACHED_GETS = 200;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    /** A completed scan and the token of the tenant that owns it. */
    record Completed(String scanId, String token) {
    }

    record CellRun(LoadReport.Cell cell, Completed anyCompleted) {
    }

    /** One scan's outcome: latency in ms when it completed, the refusals it met, and whether it was an error. */
    private record ScanRun(long latencyMs, int refusals, boolean error, Completed completed) {
    }

    private record Response(int status, String body, String retryAfter) {
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]).normalize();
        int exit = 0;
        try (LoadStack stack = LoadStack.start()) {
            List<LoadReport.Cell> cells = new ArrayList<>();
            Completed cachedScan = null;
            for (String size : List.of("small", "normal", "large")) {
                publish(stack, size);
                for (int concurrency : CONCURRENCY) {
                    CellRun run = runCell(stack, concurrency, size);
                    cells.add(run.cell());
                    System.out.println("cell " + concurrency + "/" + size + ": " + run.cell());
                    if (size.equals("normal") && run.anyCompleted() != null) {
                        cachedScan = run.anyCompleted();
                    }
                }
            }
            if (cachedScan == null) {
                throw new IllegalStateException("no normal scan completed; nothing to retrieve");
            }
            LoadReport report = new LoadReport(machine(), Runtime.getRuntime().availableProcessors(),
                    System.getProperty("java.version"), cells, cachedPass(stack, cachedScan));
            Files.writeString(out, report.render());
            System.out.println("Wrote " + out);
        } catch (Throwable e) {
            System.err.println("Load run failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            exit = 1;
        }
        System.exit(exit);
    }

    static String machine() {
        return System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch");
    }

    /** Publishes the ruleset of one size: 1, 3 or 300 rules, each with its unit, and makes it the current one. */
    static void publish(LoadStack stack, String size) {
        PostgresTestDatabase db = stack.db();
        ScanSeeds.retireActiveScans(db.admin());
        List<String> predicates = new ArrayList<>();
        List<String> locators = new ArrayList<>();
        switch (size) {
            case "small":
                predicates.add(shape(0));
                locators.add("nist:ac-1");
                break;
            case "normal":
                for (int i = 0; i < 3; i++) {
                    predicates.add(shape(i));
                    locators.add("nist:ac-" + (i + 1));
                }
                break;
            case "large":
                for (int i = 0; i < 300; i++) {
                    predicates.add(shape(i));
                    locators.add("nist:ld-" + (i + 1));
                }
                break;
            default:
                throw new IllegalArgumentException("unknown size");
        }
        ScanSeeds.withUnits(db, ScanSeeds.publishedRuleset(db, predicates, locators), locators);
    }

    private static String shape(int i) {
        String root;
        switch (i % 3) {
            case 0:
                root = "{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}";
                break;
            case 1:
                root = "{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}";
                break;
            default:
                root = "{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}";
                break;
        }
        return "{\"schemaVersion\":\"predicate/1\",\"root\":" + root + "}";
    }

    static CellRun runCell(LoadStack stack, int concurrency, String size) throws Exception {
        int tenantCount = (concurrency + 1) / 2;
        List<String> tokens = new ArrayList<>();
        for (int t = 0; t < tenantCount; t++) {
            TenantId id = TenantId.of(UUID.randomUUID().toString());
            stack.db().seedTenant(id, "ACTIVE");
            tokens.add(TestTenantAuthenticator.tokenFor(id, "load"));
        }
        DistributionSummary cost = stack.workerRegistry().summary("comply.scan.cost_micros");
        double amountBefore = cost.totalAmount();
        long countBefore = cost.count();
        int pushErrorsBefore = stack.pushErrors();
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        List<Future<ScanRun>> futures = new ArrayList<>();
        for (int i = 0; i < SCANS_PER_CELL; i++) {
            int index = i;
            String token = tokens.get(i % tenantCount);
            Callable<ScanRun> task = () -> oneScan(stack.apiPort(), token, size, concurrency, index,
                    start.minusSeconds(index));
            futures.add(pool.submit(task));
        }
        List<Long> latencies = new ArrayList<>();
        int errors = 0;
        int refusals = 0;
        Completed any = null;
        for (Future<ScanRun> future : futures) {
            ScanRun run = future.get();
            refusals += run.refusals();
            if (run.error()) {
                errors++;
            } else {
                latencies.add(run.latencyMs());
                any = run.completed();
            }
        }
        pool.shutdown();
        // The worker records the measurement just after the terminal move the client has already seen.
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (cost.count() - countBefore < latencies.size() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        errors += stack.pushErrors() - pushErrorsBefore;
        long deltaCount = cost.count() - countBefore;
        long meanCost = deltaCount == 0 ? 0 : Math.round((cost.totalAmount() - amountBefore) / deltaCount);
        long p50 = latencies.isEmpty() ? 0 : LoadStats.percentile(latencies, 0.50);
        long p95 = latencies.isEmpty() ? 0 : LoadStats.percentile(latencies, 0.95);
        return new CellRun(new LoadReport.Cell(concurrency, size, SCANS_PER_CELL, p50, p95, errors, refusals, meanCost),
                any);
    }

    private static ScanRun oneScan(int port, String token, String size, int concurrency, int index, Instant observedAt)
            throws Exception {
        String base = "http://127.0.0.1:" + port;
        String at = observedAt.toString();
        Response context = send("POST", base + "/v1/operating-contexts", token,
                "{\"assertions\":[" + assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", at)
                        // A fact no published rule needs is refused, so the one-rule ruleset gets one assertion.
                        + (size.equals("small") ? "" : "," + assertion("hipaa.entity_type",
                                "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", at)) + "]}",
                null);
        if (context.status() != 201) {
            return failed(0, "context " + context.status() + " " + context.body());
        }
        String contextId = JSON.readTree(context.body()).path("contextVersionId").asText();
        Response scope = send("POST", base + "/v1/assessment-scopes", token,
                "{\"contextVersionId\":\"" + contextId + "\",\"regulations\":{\"include\":[\"nist\"]},\"items\":[]}",
                null);
        if (scope.status() != 201) {
            return failed(0, "scope " + scope.status() + " " + scope.body());
        }
        String scopeId = JSON.readTree(scope.body()).path("scopeVersionId").asText();
        String scanBody = "{\"contextVersionId\":\"" + contextId + "\",\"scopeVersionId\":\"" + scopeId + "\"}";
        String key = "load-" + size + "-" + concurrency + "-" + index;
        int refusals = 0;
        Response accepted;
        while (true) {
            accepted = send("POST", base + "/v1/scans", token, scanBody, key);
            if (accepted.status() == 429 && code(accepted).equals("ADMISSION_LIMIT")) {
                refusals++;
                long seconds = accepted.retryAfter() == null ? 1 : Long.parseLong(accepted.retryAfter());
                Thread.sleep(seconds * 1000);
                if (refusals > 20) {
                    return failed(refusals, "too many refusals");
                }
                continue;
            }
            break;
        }
        long acceptedAt = System.nanoTime();
        if (accepted.status() != 202) {
            return failed(refusals, "accept " + accepted.status() + " " + accepted.body());
        }
        String scanId = JSON.readTree(accepted.body()).path("scanId").asText();
        long delay = 50;
        long deadline = acceptedAt + SCAN_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Response status = send("GET", base + "/v1/scans/" + scanId, token, null, null);
            if (status.status() == 200) {
                String state = JSON.readTree(status.body()).path("status").asText();
                if (state.equals("COMPLETED")) {
                    long ms = Duration.ofNanos(System.nanoTime() - acceptedAt).toMillis();
                    return new ScanRun(ms, refusals, false, new Completed(scanId, token));
                }
                if (state.equals("FAILED_PERMANENT") || state.equals("EXPIRED") || state.equals("CANCELLED")) {
                    return failed(refusals, "scan ended " + state);
                }
            }
            Thread.sleep(delay);
            delay = Math.min(delay * 2, 800);
        }
        return failed(refusals, "timeout");
    }

    private static final AtomicInteger REASONS = new AtomicInteger();

    /** The first few reasons go to stderr so a failed cell can be understood; they carry statuses and problem bodies. */
    private static ScanRun failed(int refusals, String why) {
        if (REASONS.incrementAndGet() <= 5) {
            System.err.println("scan error: " + why);
        }
        return new ScanRun(0, refusals, true, null);
    }

    private static String code(Response response) throws IOException {
        return JSON.readTree(response.body()).path("code").asText();
    }

    private static String assertion(String factId, String value, String observedAt) {
        return "{\"factId\":\"" + factId + "\",\"factVersion\":1,\"subject\":\"acme-corp\",\"value\":" + value
                + ",\"source\":\"ORGANIZATION\",\"method\":\"DECLARED\",\"observedAt\":\"" + observedAt
                + "\",\"verification\":\"SELF_ATTESTED\"}";
    }

    private static Response send(String method, String url, String token, String json, String key) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(130))
                .header("Authorization", "Bearer " + token).header("Accept", "application/json");
        if (json != null) {
            request.header("Content-Type", "application/json");
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        request.method(method, json == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json));
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body(), response.headers().firstValue("Retry-After")
                .orElse(null));
    }

    /** 200 sequential GETs of one completed scan's result; every answer must be 200 or the report would be wrong. */
    static LoadReport.Cached cachedPass(LoadStack stack, Completed scan) throws Exception {
        String url = "http://127.0.0.1:" + stack.apiPort() + "/v1/scans/" + scan.scanId() + "/result";
        List<Long> latencies = new ArrayList<>();
        int bad = 0;
        for (int i = 0; i < CACHED_GETS; i++) {
            long begin = System.nanoTime();
            Response response = send("GET", url, scan.token(), null, null);
            latencies.add(Duration.ofNanos(System.nanoTime() - begin).toMillis());
            if (response.status() != 200) {
                bad++;
            }
        }
        if (bad > 0) {
            throw new IllegalStateException(bad + " cached GETs did not answer 200");
        }
        Collections.sort(latencies);
        return new LoadReport.Cached(CACHED_GETS, LoadStats.percentile(latencies, 0.95));
    }
}
