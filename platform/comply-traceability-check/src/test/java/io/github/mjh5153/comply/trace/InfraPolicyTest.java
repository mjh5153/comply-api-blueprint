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
    /** ADR-011: Flyway 11's default transactional lock opens a second connection, so each API instance can hold 2. */
    static final int FLYWAY_CONNECTIONS_PER_API_INSTANCE = 2;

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

        assertThat(module("cloudrun-service")).contains("var.max_instances >= 1 && var.max_instances <= 10");
        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            int apiInstances = intSetting(env, "api_max_instances");
            int workerInstances = intSetting(env, "scan_worker_max_instances");
            int maxConnections = intSetting(env, "max_connections");
            int budget = apiInstances * apiPool + workerInstances * workerPool
                    + INGESTION_PARALLELISM * ingestionPool + FLYWAY_CONNECTIONS_PER_API_INSTANCE * apiInstances
                    + RESERVED_CONNECTIONS;

            assertThat(apiInstances).as("%s api instances stay within the cloudrun-service cap", name)
                    .isBetween(1, 10);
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
