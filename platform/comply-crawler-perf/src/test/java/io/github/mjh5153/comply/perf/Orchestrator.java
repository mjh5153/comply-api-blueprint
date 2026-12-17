package io.github.mjh5153.comply.perf;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.perf.OriginPlan.Epoch;
import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Runs scenarios: a synthetic registry, the fake origin's stubs, an untimed priming run for warm scenarios, then the
 * timed run, and around it what the harness observes (origin journal, politeness, source_check rows, targets).
 */
public final class Orchestrator implements AutoCloseable {
    static final String BUCKET = "comply-perf-raw";

    private final Path workDir;
    private final ChildLauncher launcher;
    private final String mode;
    private final PostgresTestDatabase db;
    private final GenericContainer<?> fakeGcs;
    private final String gcsEndpoint;
    private final PerfOrigin origin;
    private final Path rootPem;
    private List<OriginRequest> lastJournal = List.of();

    private Orchestrator(Path workDir, ChildLauncher launcher, String mode, PostgresTestDatabase db,
            GenericContainer<?> fakeGcs, String gcsEndpoint, PerfOrigin origin, Path rootPem) {
        this.workDir = workDir;
        this.launcher = launcher;
        this.mode = mode;
        this.db = db;
        this.fakeGcs = fakeGcs;
        this.gcsEndpoint = gcsEndpoint;
        this.origin = origin;
        this.rootPem = rootPem;
    }

    public static Orchestrator start(Path workDir, ChildLauncher launcher, String mode) {
        PostgresTestDatabase db = PostgresTestDatabase.get();
        GenericContainer<?> fakeGcs = new GenericContainer<>(DockerImageName.parse("fsouza/fake-gcs-server:1.56.1"))
                .withExposedPorts(4443)
                .withCommand("-scheme", "http", "-port", "4443");
        PerfOrigin origin = null;
        try {
            fakeGcs.start();
            String endpoint = "http://" + fakeGcs.getHost() + ":" + fakeGcs.getMappedPort(4443);
            try (Storage storage = StorageOptions.newBuilder().setHost(endpoint).setProjectId("comply-perf")
                    .setCredentials(NoCredentials.getInstance()).build().getService()) {
                storage.create(BucketInfo.of(BUCKET));
            }
            PerfCertificates certs = PerfCertificates.create();
            origin = PerfOrigin.start(certs);
            Path rootPem = certs.writeRootPem(workDir);
            return new Orchestrator(workDir, launcher, mode, db, fakeGcs, endpoint, origin, rootPem);
        } catch (Exception e) {
            if (origin != null) {
                origin.close();
            }
            fakeGcs.stop();
            throw new IllegalStateException("cannot start the perf harness: " + e.getMessage(), e);
        }
    }

    /** One run at the scenario's size; warm scenarios are primed first, untimed. */
    public RunResult run(Scenario s) {
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        List<SyntheticSource> sources = RegistryGenerator.sources(s, tag);
        OriginPlan plan = OriginPlan.of(s, sources);
        Duration cap = Duration.ofSeconds(s.capSeconds());

        if (!s.cold()) {
            Path registry = writeRegistry(tag + "-prime", RegistryGenerator.files(sources, 60));
            origin.stub(plan.stubs(Epoch.PRIME));
            ChildLauncher.Launch prime = launcher.run(config(tag + "-prime", registry, Duration.ofDays(-1)), cap);
            checkPriming(s.name(), prime, workDir.resolve("result-" + tag + "-prime.json"), workDir);
        }

        Path registry = writeRegistry(tag + "-timed", RegistryGenerator.files(sources, s.maxRequestsPerMinute()));
        origin.stub(plan.stubs(Epoch.TIMED));
        LocalDate scheduledDate = LocalDate.now(ZoneOffset.UTC);
        Path resultFile = workDir.resolve("result-" + tag + "-timed.json");
        ChildLauncher.Launch launch = launcher.run(config(tag + "-timed", registry, Duration.ZERO), cap);

        List<String> harnessBreaches = new ArrayList<>();
        ChildResult child = readResult(resultFile, launch, harnessBreaches);
        lastJournal = origin.journal();
        writeJournal(workDir.resolve("journal-" + tag + "-timed.csv"), lastJournal);
        Map<String, Long> minInterval = plan.minIntervalMillisByHost(s.maxRequestsPerMinute());
        List<String> violations = PolitenessAuditor.violations(lastJournal, minInterval);
        long firstGapShortfall = PolitenessAuditor.firstGapShortfallMaxMs(lastJournal, minInterval);

        Checks checks = checks(tag, scheduledDate);
        Map<String, Fault> faultBySourceId = new TreeMap<>();
        for (SyntheticSource source : sources) {
            faultBySourceId.put(source.sourceId(), plan.fault(source));
        }
        RunResult partial = new RunResult(s.name(), s.sources(), mode, child, launch.oom(), launch.timedOut(),
                violations.size(), firstGapShortfall, p95(lastJournal), checks.unchangedRatioPct(),
                checks.failuresByClass(), List.of());
        List<String> breaches = new ArrayList<>(harnessBreaches);
        breaches.addAll(TargetCheck.breaches(s, partial, checks.outcomeBySourceId(), faultBySourceId));
        if (!violations.isEmpty()) {
            breaches.add("politeness: " + violations.get(0));
        }
        return partial.withBreaches(List.copyOf(breaches));
    }

    public List<OriginRequest> lastJournal() {
        return lastJournal;
    }

    private Path writeRegistry(String name, Map<String, String> files) {
        Path dir = workDir.resolve("registry-" + name);
        try {
            Files.createDirectories(dir);
            for (Map.Entry<String, String> file : files.entrySet()) {
                Files.writeString(dir.resolve(file.getKey()), file.getValue(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return dir;
    }

    /** The origin's view of the timed run, kept beside the child logs for diagnosing a breach. */
    static void writeJournal(Path file, List<OriginRequest> journal) {
        StringBuilder csv = new StringBuilder("host,startedAtMillis,totalMillis,status,path\n");
        journal.stream().sorted(Comparator.comparing(OriginRequest::host)
                        .thenComparingLong(OriginRequest::startedAtMillis))
                .forEach(r -> csv.append(r.host()).append(',').append(r.startedAtMillis()).append(',')
                        .append(r.totalMillis()).append(',').append(r.status()).append(',').append(r.path())
                        .append('\n'));
        try {
            Files.writeString(file, csv, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Each child gets a fresh ingestion_rw login, as each Cloud Run execution would. */
    private Path config(String name, Path registry, Duration clockOffset) {
        PostgresTestDatabase.Login login = db.loginAs("ingestion_rw");
        Path resultFile = workDir.resolve("result-" + name + ".json");
        try {
            Files.deleteIfExists(resultFile);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Path file = workDir.resolve("child-" + name + ".properties");
        new ChildConfig(login.url(), login.username(), login.password(), origin.httpsPort(), rootPem, registry,
                gcsEndpoint, BUCKET, clockOffset, resultFile).write(file);
        return file;
    }

    /**
     * The child's measurements. PerfCrawler writes no file when the job throws or Spring fails to start, so a missing
     * or unreadable file is a failed run: a zeroed result with a non-zero exit, never a success.
     */
    static ChildResult readResult(Path resultFile, ChildLauncher.Launch launch, List<String> breaches) {
        if (Files.isRegularFile(resultFile)) {
            try {
                ChildResult read = ChildResult.read(resultFile);
                return launch.exitCode() == read.exitCode() ? read : read.withExitCode(launch.exitCode());
            } catch (UncheckedIOException e) {
                breaches.add("child result unreadable: " + e.getMessage());
            }
        } else if (launch.exitCode() == 0) {
            breaches.add("child exited 0 but wrote no result");
        }
        int exit = launch.exitCode() != 0 ? launch.exitCode() : 1;
        return new ChildResult(exit, 0, 0, 0, 0, 0, 0, 0, null, 0, 0, 0, 0);
    }

    /**
     * A priming run counts only if the child exited 0 within the cap and wrote a readable result; anything else
     * aborts the scenario, since the timed run would measure against a missing baseline.
     */
    static void checkPriming(String scenario, ChildLauncher.Launch prime, Path resultFile, Path workDir) {
        List<String> problems = new ArrayList<>();
        ChildResult result = readResult(resultFile, prime, problems);
        if (prime.timedOut()) {
            problems.add("timed out");
        }
        if (result.exitCode() != 0 || !problems.isEmpty()) {
            throw new IllegalStateException("priming run failed for " + scenario + ": " + prime + " "
                    + problems + " (see the child logs in " + workDir + ")");
        }
    }

    /** Nearest-rank p95 of the origin's total serve time per request. */
    static double p95(List<OriginRequest> journal) {
        if (journal.isEmpty()) {
            return 0;
        }
        long[] totals = journal.stream().mapToLong(OriginRequest::totalMillis).sorted().toArray();
        int rank = (int) Math.ceil(0.95 * totals.length);
        return totals[Math.max(0, rank - 1)];
    }

    record Checks(double unchangedRatioPct, Map<String, Integer> failuresByClass,
            Map<String, String> outcomeBySourceId) {
    }

    private Checks checks(String tag, LocalDate scheduledDate) {
        record Row(String sourceId, String requestKey, String outcome, String failureClass) {
        }
        List<Row> rows = db.admin().sql("select source_id, request_key, outcome, failure_class "
                        + "from comply.source_check where source_id like ? and scheduled_date = ?")
                .param("perf-" + tag + "-%").param(scheduledDate)
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .list();
        long unchanged = rows.stream().filter(r -> r.outcome().equals("UNCHANGED")).count();
        double ratio = rows.isEmpty() ? 0 : unchanged * 100.0 / rows.size();
        Map<String, Integer> failures = new TreeMap<>();
        Map<String, String> outcomes = new HashMap<>();
        for (Row row : rows) {
            if (row.outcome().equals("FAILED")) {
                failures.merge(row.failureClass(), 1, Integer::sum);
            }
            outcomes.merge(row.sourceId(), outcome(row.outcome(), row.failureClass()), Orchestrator::worse);
        }
        return new Checks(ratio, failures, outcomes);
    }

    private static String outcome(String outcome, String failureClass) {
        return outcome.equals("FAILED") ? "FAILED:" + failureClass : outcome;
    }

    /** FAILED:<class> beats CHANGED_STORED beats UNCHANGED; the first failure seen is kept. */
    static String worse(String a, String b) {
        return severity(b) > severity(a) ? b : a;
    }

    private static int severity(String outcome) {
        if (outcome.startsWith("FAILED")) {
            return 2;
        }
        return outcome.equals("CHANGED_STORED") ? 1 : 0;
    }

    @Override
    public void close() {
        try {
            origin.close();
        } finally {
            fakeGcs.stop();
        }
    }
}
