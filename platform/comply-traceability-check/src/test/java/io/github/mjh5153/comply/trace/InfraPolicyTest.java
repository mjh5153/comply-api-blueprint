package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** The text between the braces of the single block starting with {@code header} (braces are balanced here). */
    static String block(String text, String header) {
        int start = text.indexOf(header);
        assertThat(start).as("block %s", header).isGreaterThanOrEqualTo(0);
        assertThat(text.indexOf(header, start + 1)).as("block %s occurs once", header).isNegative();
        int open = text.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            if (text.charAt(i) == '{') {
                depth++;
            } else if (text.charAt(i) == '}' && --depth == 0) {
                return text.substring(open + 1, i);
            }
        }
        throw new AssertionError("unterminated block " + header);
    }

    /** A literal numeric setting, read only inside the env's single module "stack" block, exactly once. */
    static int intSetting(String envText, String key) {
        String stack = block(envText, "module \"stack\"");
        Matcher m = Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*=\\s*(\\d+)\\s*$").matcher(stack);
        assertThat(m.find()).as("literal numeric setting %s in module stack", key).isTrue();
        int value = Integer.parseInt(m.group(1));
        assertThat(m.find()).as("setting %s appears exactly once in module stack", key).isFalse();
        return value;
    }

    static int connectionBudget(String envName) throws IOException {
        String env = env(envName);
        int apiInstances = intSetting(env, "api_max_instances");
        return apiInstances * poolSize("comply-api")
                + apiInstances * publisherPoolSize()
                + apiInstances * relayPoolSize()
                + apiInstances * disposerPoolSize()
                + intSetting(env, "scan_worker_max_instances") * poolSize("comply-scan-worker")
                + INGESTION_PARALLELISM * poolSize("comply-ingestion")
                + FLYWAY_CONNECTIONS_PER_API_INSTANCE * apiInstances
                + RESERVED_CONNECTIONS;
    }

    static void assertWired(String stackBlock, String key, String variable) {
        assertThat(stackBlock).containsPattern("(?m)^\\s*" + key + "\\s*=\\s*var\\." + variable + "\\s*$");
    }

    /** {@code key = value} on a line of its own, whatever alignment terraform fmt chose. */
    static void assertSetting(String text, String key, String value) {
        assertThat(text).containsPattern(
                "(?m)^\\s*" + Pattern.quote(key) + "\\s*=\\s*" + Pattern.quote(value) + "\\s*$");
    }

    static int poolSize(String runtime) throws IOException {
        String yaml = Files.readString(RepoPaths.platformRoot()
                .resolve(runtime).resolve("src/main/resources/application.yaml"));
        Matcher m = Pattern.compile("(?m)^\\s*maximum-pool-size:\\s*(\\d+)\\s*$").matcher(yaml);
        assertThat(m.find()).as("%s maximum-pool-size", runtime).isTrue();
        return Integer.parseInt(m.group(1));
    }

    static int publisherPoolSize() throws IOException {
        String yaml = Files.readString(RepoPaths.platformRoot()
                .resolve("comply-api").resolve("src/main/resources/application.yaml"));
        Matcher m = Pattern.compile("(?m)^\\s*publisher-pool-size:\\s*(\\d+)\\s*$").matcher(yaml);
        assertThat(m.find()).as("comply-api publisher-pool-size").isTrue();
        return Integer.parseInt(m.group(1));
    }

    /** The outbox relay's own pool (decision 14): every API instance may hold this many extra connections. */
    static int relayPoolSize() throws IOException {
        String yaml = Files.readString(RepoPaths.platformRoot()
                .resolve("comply-api").resolve("src/main/resources/application.yaml"));
        Matcher m = Pattern.compile("(?m)^\\s*relay-pool-size:\\s*(\\d+)\\s*$").matcher(yaml);
        assertThat(m.find()).as("comply-api relay-pool-size").isTrue();
        return Integer.parseInt(m.group(1));
    }

    /** The disposer's own pool (DEC-DISPOSER-ROLE, decision 1): every API instance may hold this many extra connections. */
    static int disposerPoolSize() throws IOException {
        String yaml = Files.readString(RepoPaths.platformRoot()
                .resolve("comply-api").resolve("src/main/resources/application.yaml"));
        Matcher m = Pattern.compile("(?m)^\\s*disposer-pool-size:\\s*(\\d+)\\s*$").matcher(yaml);
        assertThat(m.find()).as("comply-api disposer-pool-size").isTrue();
        return Integer.parseInt(m.group(1));
    }

    @Test
    @Tag("DATA-14")
    @Tag("DEC-DISPOSER-ROLE")
    void DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily() throws IOException {
        String stack = module("comply-stack");
        String api = block(stack, "module \"api\"");
        String job = block(stack, "resource \"google_cloud_scheduler_job\" \"disposition_run\"");

        assertThat(block(block(stack, "module \"secrets\""), "accessors = {"))
                .containsPattern("(?m)^\\s*\"comply-db-disposer-credential\"\\s*=\\s*\\[\"api\", \"bootstrap\"\\]\\s*$");
        assertSetting(block(api, "env = {"), "COMPLY_DISPOSER_DB_URL",
                "\"jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require\"");
        assertSetting(block(api, "env = {"), "COMPLY_DISPOSER_DB_USERNAME", "\"comply_disposer\"");
        assertSetting(block(api, "env_from_sm = {"), "COMPLY_DISPOSER_DB_PASSWORD",
                "module.secrets.ids[\"comply-db-disposer-credential\"]");
        // The password is never a literal in the plain environment.
        assertThat(block(api, "env = {")).doesNotContain("COMPLY_DISPOSER_DB_PASSWORD");
        assertSetting(job, "name", "\"comply-disposition-run\"");
        assertSetting(job, "schedule", "\"17 3 * * *\"");
        assertSetting(job, "time_zone", "\"Etc/UTC\"");
        assertSetting(job, "uri", "\"${module.api.uri}/internal/disposition/run\"");
        assertSetting(job, "service_account_email", "module.iam.emails[\"scheduler\"]");
        assertSetting(job, "audience", "var.scheduler_audience");
        // The job never retries; the next day's run picks up what is left.
        assertSetting(block(job, "retry_config {"), "retry_count", "0");
        // The disposer secret is read by the api and the bootstrap job, and referenced only in their env_from_sm.
        assertThat(block(block(stack, "module \"secrets\""), "accessors = {"))
                .doesNotContainPattern("(?m)^\\s*\"comply-db-disposer-credential\"\\s*=\\s*\\[[^\\]]*\"(scan|ingestion)\"");
        assertThat(stack.split(Pattern.quote("comply-db-disposer-credential"), -1).length - 1).isEqualTo(3);
        assertSetting(block(block(stack, "module \"bootstrap_job\""), "env_from_sm = {"),
                "COMPLY_DISPOSER_DB_PASSWORD", "module.secrets.ids[\"comply-db-disposer-credential\"]");
        // Decision 14: one relay and one disposer connection per API instance keep prod at 48 of 50 and dev at 21.
        assertThat(connectionBudget("prod")).isEqualTo(48);
        assertThat(connectionBudget("dev")).isEqualTo(21);
    }

    @Test
    @Tag("GCP-08")
    @Tag("GCP-10")
    void GCP08_GCP10_theBootstrapJobRunsTheLoginScriptWithSecretReferencesOnly() throws IOException {
        String stack = module("comply-stack");
        String job = block(stack, "module \"bootstrap_job\"");
        String accessors = block(block(stack, "module \"secrets\""), "accessors = {");

        assertSetting(job, "source", "\"../cloudrun-job\"");
        assertSetting(job, "name", "\"comply-db-bootstrap\"");
        assertSetting(job, "image", "var.bootstrap_image");
        assertSetting(job, "service_account_email", "module.iam.emails[\"bootstrap\"]");
        assertSetting(job, "command",
                "[\"/bin/sh\", \"-c\", file(\"${path.module}/db-bootstrap.sh\"), \"db-bootstrap\"]");
        assertSetting(block(job, "env = {"), "COMPLY_DB_HOST", "module.cloudsql.private_ip");
        assertSetting(block(job, "env = {"), "PGSSLMODE", "\"require\"");
        assertThat(block(job, "env = {")).doesNotContain("PASSWORD");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("COMPLY_DB_ADMIN_PASSWORD", "comply-db-admin-credential");
        secrets.put("COMPLY_MIGRATOR_PASSWORD", "comply-db-migrator-credential");
        secrets.put("COMPLY_API_DB_PASSWORD", "comply-db-api-credential");
        secrets.put("COMPLY_WORKER_DB_PASSWORD", "comply-db-worker-credential");
        secrets.put("COMPLY_INGESTION_DB_PASSWORD", "comply-db-ingestion-credential");
        secrets.put("COMPLY_RELAY_DB_PASSWORD", "comply-db-relay-credential");
        secrets.put("COMPLY_DISPOSER_DB_PASSWORD", "comply-db-disposer-credential");
        secrets.put("COMPLY_PUBLISHER_DB_PASSWORD", "comply-db-publisher-credential");
        String fromSm = block(job, "env_from_sm = {");
        for (Map.Entry<String, String> s : secrets.entrySet()) {
            assertSetting(fromSm, s.getKey(), "module.secrets.ids[\"" + s.getValue() + "\"]");
        }
        assertThat(fromSm.lines().filter(l -> l.contains("="))).hasSize(secrets.size());

        // Only the bootstrap account reads the admin secret, and only the bootstrap job references it.
        assertSetting(accessors, "\"comply-db-admin-credential\"", "[\"bootstrap\"]");
        assertThat(stack.split(Pattern.quote("comply-db-admin-credential"), -1).length - 1).isEqualTo(2);
        assertThat(block(stack, "module \"api\"")).doesNotContain("comply-db-admin-credential");
        assertSetting(module("iam"), "bootstrap", "[\"roles/logging.logWriter\"]");

        // The job module passes command and args through, empty by default.
        String jobModule = module("cloudrun-job");
        assertSetting(block(jobModule, "variable \"command\""), "default", "[]");
        assertSetting(block(jobModule, "variable \"args\""), "default", "[]");
        assertSetting(jobModule, "command", "var.command");
        assertSetting(jobModule, "args", "var.args");

        // The script reads passwords from the environment only, and stops on the first error.
        String script = Files.readString(TF.resolve("modules/comply-stack/db-bootstrap.sh"));
        assertThat(script).contains("\\getenv", "ON_ERROR_STOP=1", "VERBOSITY=terse", "set -eu")
                .doesNotContainPattern("(?i)PASSWORD\\s+'")
                .doesNotContainPattern("(?i)PGPASSWORD=[^\\\\$]");
        for (String name : List.of("dev", "prod")) {
            assertSetting(block(env(name), "module \"stack\""), "bootstrap_image", "var.bootstrap_image");
        }
    }

    @Test
    @Tag("SEC-01")
    @Tag("DEC-IDP")
    void SEC01_DECIDP_onlyTheApiLetsTenantTokensPastCloudRunIamAndNothingIsPublic() throws IOException {
        String run = module("cloudrun-service");
        String stack = module("comply-stack");

        assertSetting(block(run, "variable \"invoker_iam_disabled\""), "default", "false");
        assertSetting(block(run, "resource \"google_cloud_run_v2_service\" \"this\""), "invoker_iam_disabled",
                "var.invoker_iam_disabled");
        assertSetting(block(stack, "module \"api\""), "invoker_iam_disabled", "true");
        assertThat(block(stack, "module \"scan_worker\"")).doesNotContain("invoker_iam_disabled");
        assertThat(stack.split("invoker_iam_disabled", -1).length - 1).as("set once, on the api").isEqualTo(1);
        assertThat(allTerraform()).doesNotContain("\"allUsers\"", "\"allAuthenticatedUsers\"");
    }

    @Test
    @Tag("SEC-01")
    void SEC01_theOperatorTenantAndThePublisherLoginAreWiredToTheApi() throws IOException {
        String stack = module("comply-stack");
        String api = block(stack, "module \"api\"");
        String jdbc = "\"jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require\"";

        assertSetting(block(stack, "variable \"operator_tenant_id\""), "default", "\"\"");
        assertSetting(block(api, "env = {"), "COMPLY_OPERATOR_TENANT_ID", "var.operator_tenant_id");
        assertSetting(block(api, "env = {"), "COMPLY_PUBLISHER_DB_URL", jdbc);
        assertSetting(block(api, "env = {"), "COMPLY_PUBLISHER_DB_USER", "\"comply_publisher\"");
        assertSetting(block(api, "env_from_sm = {"), "COMPLY_PUBLISHER_DB_PASSWORD",
                "module.secrets.ids[\"comply-db-publisher-credential\"]");
        assertThat(block(api, "env = {")).doesNotContain("COMPLY_PUBLISHER_DB_PASSWORD");
        assertSetting(block(block(stack, "module \"secrets\""), "accessors = {"),
                "\"comply-db-publisher-credential\"", "[\"api\", \"bootstrap\"]");
        assertThat(block(stack, "module \"scan_worker\"")).doesNotContain("PUBLISHER", "OPERATOR_TENANT");

        assertSetting(block(stack, "output \"api_uri\""), "value", "module.api.uri");
        assertSetting(block(stack, "output \"dlq_subscription_id\""), "value", "module.pubsub.dlq_subscription_id");
        assertSetting(block(stack, "output \"bootstrap_job_name\""), "value", "module.bootstrap_job.name");
        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            assertSetting(block(env, "module \"stack\""), "operator_tenant_id", "var.operator_tenant_id");
            assertSetting(block(env, "variable \"operator_tenant_id\""), "default", "\"\"");
            assertSetting(block(env, "output \"api_uri\""), "value", "module.stack.api_uri");
            assertSetting(block(env, "output \"dlq_subscription_id\""), "value", "module.stack.dlq_subscription_id");
            assertSetting(block(env, "output \"bootstrap_job_name\""), "value", "module.stack.bootstrap_job_name");
        }
    }

    @Test
    @Tag("RGW-TF-01")
    void RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin() throws IOException {
        String web = module("cloudrun-web");
        String service = block(web, "resource \"google_cloud_run_v2_service\" \"this\"");
        String stack = module("comply-stack");
        String webModule = block(stack, "module \"web\"");
        String webEnv = block(webModule, "env = {");

        // The module: public static pages, 128 MiB, scales to zero, digest-pinned, no secrets, no VPC, no database.
        assertSetting(service, "ingress", "\"INGRESS_TRAFFIC_ALL\"");
        assertSetting(service, "invoker_iam_disabled", "true");
        assertSetting(service, "service_account", "var.service_account_email");
        assertSetting(block(service, "scaling {"), "min_instance_count", "0");
        assertSetting(block(service, "scaling {"), "max_instance_count", "var.max_instances");
        assertSetting(block(service, "limits = {"), "memory", "\"128Mi\"");
        assertSetting(block(service, "ports {"), "container_port", "8080");
        assertThat(web).contains("@sha256:[0-9a-f]{64}$", "var.max_instances >= 1 && var.max_instances <= 4")
                .doesNotContain("secret_key_ref", "value_source", "vpc_access", "cloud_sql_instance", "volumes");
        assertSetting(block(block(service, "lifecycle {"), "postcondition {"), "condition",
                "contains(self.urls, var.origin)");
        assertSetting(block(web, "output \"uri\""), "value",
                "one([for url in google_cloud_run_v2_service.this.urls : url if url == var.origin])");

        // The stack: its own keyless account with no roles, and the three page settings only.
        assertSetting(webModule, "source", "\"../cloudrun-web\"");
        assertSetting(webModule, "image", "var.web_image");
        assertSetting(webModule, "service_account_email", "module.iam.emails[\"web\"]");
        assertSetting(webModule, "origin", "local.web_origin");
        assertSetting(webEnv, "COMPLY_API_ORIGIN",
                "var.web_api_origin_use_custom ? local.api_public_origin : module.api.uri");
        assertSetting(webEnv, "COMPLY_FIREBASE_API_KEY", "var.firebase_api_key");
        assertSetting(webEnv, "COMPLY_OPERATOR_TENANT_ID", "var.operator_idp_tenant_id");
        assertThat(webEnv.lines().filter(l -> l.contains("="))).hasSize(3);
        assertThat(webModule).doesNotContain("env_from_sm", "module.secrets", "cloudsql", "vpc");
        assertSetting(module("iam"), "web", "[]");
        assertThat(module("iam")).contains("toset([\"api\", \"ingestion\", \"scan\", \"web\"])");
        assertThat(block(stack, "variable \"firebase_api_key\"")).contains("sensitive   = true");

        // The API allows that origin, plus the custom web origin when one is set, and Terraform derives both before
        // comply-web exists.
        assertSetting(block(block(stack, "module \"api\""), "env = {"), "COMPLY_WEB_ORIGINS",
                "join(\",\", compact([local.custom_web_origin, local.web_origin]))");
        assertSetting(block(stack, "locals {"), "web_origin",
                "\"https://comply-web-${data.google_project.this.number}.${var.region}.run.app\"");
        assertThat(Files.readString(RepoPaths.platformRoot()
                .resolve("comply-api/src/main/resources/application.yaml")))
                .contains("origins: ${COMPLY_WEB_ORIGINS:}");

        assertSetting(block(stack, "output \"web_uri\""), "value", "module.web.uri");
        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            String stackBlock = block(env, "module \"stack\"");
            assertSetting(stackBlock, "web_image", "var.web_image");
            assertSetting(stackBlock, "firebase_api_key", "var.firebase_api_key");
            assertSetting(stackBlock, "operator_idp_tenant_id", "var.operator_idp_tenant_id");
            assertThat(block(env, "variable \"firebase_api_key\"")).contains("sensitive = true");
            assertSetting(block(env, "output \"web_uri\""), "value", "module.stack.web_uri");
        }
    }

    @Test
    @Tag("RGW-TF-01")
    void RGWTF01_customDomainsAreOptionalAndMapEachHostnameToItsOwnService() throws IOException {
        String stack = module("comply-stack");

        // Both hostnames default to empty, which means no mapping, the run.app origin only, and today's API URL.
        for (String name : List.of("web_domain", "api_domain")) {
            String variable = block(stack, "variable \"" + name + "\"");
            assertSetting(variable, "default", "\"\"");
            assertThat(variable).contains("var." + name + " == \"\" || can(regex(");
        }
        assertSetting(block(stack, "variable \"web_api_origin_use_custom\""), "default", "false");

        Map<String, String> routes = Map.of("web", "module.web.name", "api", "module.api.name");
        for (Map.Entry<String, String> route : routes.entrySet()) {
            String mapping = block(stack, "resource \"google_cloud_run_domain_mapping\" \"" + route.getKey() + "\"");
            assertSetting(mapping, "count", "var." + route.getKey() + "_domain == \"\" ? 0 : 1");
            assertSetting(mapping, "name", "var." + route.getKey() + "_domain");
            assertSetting(mapping, "location", "var.region");
            assertSetting(block(mapping, "metadata {"), "namespace", "var.project_id");
            assertSetting(block(mapping, "spec {"), "route_name", route.getValue());
        }

        String locals = block(stack, "locals {");
        assertSetting(locals, "custom_web_origin", "var.web_domain == \"\" ? \"\" : \"https://${var.web_domain}\"");
        assertSetting(locals, "api_public_origin", "var.api_domain == \"\" ? module.api.uri : \"https://${var.api_domain}\"");

        // Switching comply-web to the custom API hostname is refused while that hostname is not set.
        assertSetting(block(block(block(stack, "resource \"terraform_data\" \"web_api_origin_check\""), "lifecycle {"),
                "precondition {"), "condition", "!var.web_api_origin_use_custom || var.api_domain != \"\"");

        assertSetting(block(stack, "output \"web_public_url\""), "value",
                "var.web_domain == \"\" ? module.web.uri : local.custom_web_origin");
        assertSetting(block(stack, "output \"api_public_url\""), "value", "local.api_public_origin");

        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            String stackBlock = block(env, "module \"stack\"");
            for (String input : List.of("web_domain", "api_domain", "web_api_origin_use_custom")) {
                assertSetting(stackBlock, input, "var." + input);
            }
            assertSetting(block(env, "variable \"web_domain\""), "default", "\"\"");
            assertSetting(block(env, "variable \"api_domain\""), "default", "\"\"");
            assertSetting(block(env, "variable \"web_api_origin_use_custom\""), "default", "false");
            assertSetting(block(env, "output \"web_public_url\""), "value", "module.stack.web_public_url");
            assertSetting(block(env, "output \"api_public_url\""), "value", "module.stack.api_public_url");
        }
    }

    @Test
    @Tag("RGW-TF-01")
    void RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn() throws IOException {
        String stack = module("comply-stack");
        String apiEnv = block(block(stack, "module \"api\""), "env = {");
        String vertex = block(stack, "resource \"google_project_iam_member\" \"api_uses_vertex_ai\"");

        assertSetting(block(stack, "variable \"ai_proposals_enabled\""), "default", "false");
        assertSetting(block(stack, "variable \"ai_model_id\""), "default", "\"\"");
        assertSetting(block(stack, "variable \"allow_sample_draft\""), "default", "false");
        assertSetting(apiEnv, "COMPLY_AI_PROPOSALS_ENABLED", "tostring(var.ai_proposals_enabled)");
        assertSetting(apiEnv, "COMPLY_AI_VERTEX_PROJECT", "var.project_id");
        // The Vertex AI location is the region unless a dev apply names another, such as global for Gemini 3.x.
        assertSetting(block(stack, "variable \"ai_vertex_location\""), "default", "\"\"");
        assertSetting(apiEnv, "COMPLY_AI_VERTEX_LOCATION", "coalesce(var.ai_vertex_location, var.region)");
        assertSetting(apiEnv, "COMPLY_AI_VERTEX_MODEL_ID", "var.ai_model_id");
        assertThat(block(block(stack, "module \"scan_worker\""), "env = {")).doesNotContain("COMPLY_AI_");

        // Only the API's account calls Vertex AI, and only while the flag is on and a model is named.
        assertSetting(vertex, "count", "var.ai_proposals_enabled ? 1 : 0");
        assertSetting(vertex, "role", "\"roles/aiplatform.user\"");
        assertSetting(vertex, "member", "\"serviceAccount:${module.iam.emails[\"api\"]}\"");
        assertThat(vertex).contains("condition     = var.ai_model_id != \"\"");
        assertThat(allTerraform().split(Pattern.quote("roles/aiplatform"), -1).length - 1).isEqualTo(1);
        assertThat(module("project-services")).contains("\"aiplatform.googleapis.com\"");


        // The sample-draft step is allowed on dev only; prod never sets an AI or sample setting.
        assertSetting(block(block(stack, "module \"bootstrap_job\""), "env = {"), "COMPLY_ALLOW_SAMPLE_DRAFT",
                "tostring(var.allow_sample_draft)");
        String dev = env("dev");
        assertSetting(block(dev, "module \"stack\""), "allow_sample_draft", "true");
        assertSetting(block(dev, "module \"stack\""), "ai_proposals_enabled", "var.ai_proposals_enabled");
        assertSetting(block(dev, "variable \"ai_proposals_enabled\""), "default", "false");
        assertSetting(block(dev, "variable \"ai_model_id\""), "default", "\"\"");
        assertSetting(block(dev, "module \"stack\""), "ai_vertex_location", "var.ai_vertex_location");
        assertSetting(block(dev, "variable \"ai_vertex_location\""), "default", "\"\"");
        assertThat(env("prod")).doesNotContain("ai_proposals_enabled", "ai_model_id", "ai_cost_", "ai_vertex_location",
                "allow_sample_draft");
    }

    @Test
    @Tag("RGW-TF-02")
    void RGWTF02_bothCloudRunModulesIgnoreTheServiceLevelScalingBlockAndKeepTheTemplateOne() throws IOException {
        for (String name : List.of("cloudrun-service", "cloudrun-web")) {
            String service = block(module(name), "resource \"google_cloud_run_v2_service\" \"this\"");
            assertSetting(block(service, "lifecycle {"), "ignore_changes", "[scaling]");
            assertThat(block(service, "template {")).as("%s keeps the template's scaling managed", name)
                    .contains("scaling {", "min_instance_count", "max_instance_count");
        }
    }

    @Test
    @Tag("RGW-TF-03")
    void RGWTF03_theAiRatesHaveNoDefaultAndAiOnRequiresAModelALocationAndBothRates() throws IOException {
        String stack = module("comply-stack");
        String dev = env("dev");
        String apiEnv = block(block(stack, "module \"api\""), "env = {");
        for (String rate : List.of("ai_cost_input_micros_per_1k", "ai_cost_output_micros_per_1k")) {
            String variable = block(stack, "variable \"" + rate + "\"");
            assertSetting(variable, "default", "null");
            assertSetting(block(variable, "validation {"), "condition", "var." + rate + " == null || try(var." + rate
                    + " >= 0 && floor(var." + rate + ") == var." + rate + ", false)");
            assertSetting(block(dev, "variable \"" + rate + "\""), "default", "null");
            assertWired(block(dev, "module \"stack\""), rate, rate);
        }
        // AI off prices nothing; AI on reaches here only past the preconditions.
        assertSetting(apiEnv, "COMPLY_AI_COST_INPUT_MICROS_PER_1K",
                "var.ai_proposals_enabled ? tostring(coalesce(var.ai_cost_input_micros_per_1k, 0)) : \"0\"");
        assertSetting(apiEnv, "COMPLY_AI_COST_OUTPUT_MICROS_PER_1K",
                "var.ai_proposals_enabled ? tostring(coalesce(var.ai_cost_output_micros_per_1k, 0)) : \"0\"");
        String vertex = block(stack, "resource \"google_project_iam_member\" \"api_uses_vertex_ai\"");
        assertThat(vertex).contains("condition     = var.ai_model_id != \"\"",
                "condition     = var.ai_vertex_location != \"\"",
                "condition     = var.ai_cost_input_micros_per_1k != null && var.ai_cost_output_micros_per_1k != null");

        // The app has no fallback rate either, and the scan worker, which calls no model, prices tokens at 0.
        assertThat(Files.readString(RepoPaths.platformRoot().resolve("comply-api/src/main/resources/application.yaml")))
                .contains("input-micros-per-1k: ${COMPLY_AI_COST_INPUT_MICROS_PER_1K:}",
                        "output-micros-per-1k: ${COMPLY_AI_COST_OUTPUT_MICROS_PER_1K:}");
        String worker = Files.readString(RepoPaths.platformRoot()
                .resolve("comply-scan-worker/src/main/resources/application.yaml"));
        assertThat(worker).contains("input-micros-per-1k: 0", "output-micros-per-1k: 0");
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
                .contains("assertion.repository ==")
                .contains("assertion.ref == \\\"refs/heads/platform\\\"")
                .doesNotContain("refs/heads/main");
    }

    @Test
    @Tag("GCP-10")
    @Tag("GCP-11")
    @Tag("SEC-21")
    void GCP10_GCP11_SEC21_eachWorkloadHasItsOwnKeylessLeastPrivilegeServiceAccount() throws IOException {
        String iam = module("iam");
        String all = allTerraform();

        for (String account : List.of("api", "ingestion", "scan", "deploy", "publisher", "scheduler")) {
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
        assertThat(module("cloudrun-service")).contains("var.max_instances >= 1 && var.max_instances <= 10");
        // the env literals must actually reach the resources: the instance caps and the max_connections flag
        String stack = module("comply-stack");
        assertWired(block(stack, "module \"api\""), "max_instances", "api_max_instances");
        assertWired(block(stack, "module \"scan_worker\""), "max_instances", "scan_worker_max_instances");
        assertWired(block(stack, "module \"cloudsql\""), "max_connections", "max_connections");
        assertWired(block(stack, "module \"monitoring\""), "max_connections", "max_connections");
        assertThat(module("cloudsql"))
                .containsPattern("(?m)^\\s*value\\s*=\\s*tostring\\(var\\.max_connections\\)\\s*$");
        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            int apiInstances = intSetting(env, "api_max_instances");
            int maxConnections = intSetting(env, "max_connections");
            int budget = connectionBudget(name);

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
        assertThat(monitoring.split("resource \"google_monitoring_alert_policy\"", -1)).hasSize(9);
        // ADR-011: the alert must be able to fire inside the budget (prod peak 36 of 50), so 60%, not 80%
        assertThat(monitoring).contains("threshold_value = floor(var.max_connections * 0.6)");
        assertThat((int) Math.floor(intSetting(env("prod"), "max_connections") * 0.6))
                .as("alert threshold is below the prod budgeted peak").isLessThan(connectionBudget("prod"));
    }

    @Test
    @Tag("GCP-06")
    void GCP06_theRawBucketIsPrivateCreateOnlyAndNeverDeletesEvidence() throws IOException {
        String bucket = module("gcs-raw");
        String all = allTerraform();
        String rule = block(bucket, "lifecycle_rule {");

        assertSetting(bucket, "uniform_bucket_level_access", "true");
        assertSetting(bucket, "public_access_prevention", "\"enforced\"");
        assertSetting(bucket, "force_destroy", "false");
        assertSetting(block(bucket, "versioning {"), "enabled", "false");
        assertSetting(rule, "age", "365");
        assertSetting(rule, "type", "\"SetStorageClass\"");
        assertSetting(rule, "storage_class", "\"NEARLINE\"");
        assertSetting(block(bucket, "resource \"google_storage_bucket_iam_member\" \"writer\""), "role",
                "\"roles/storage.objectCreator\"");
        // Normalization reads each stored artifact back, so the writer also reads; it still cannot overwrite or delete.
        assertSetting(block(bucket, "resource \"google_storage_bucket_iam_member\" \"reader\""), "role",
                "\"roles/storage.objectViewer\"");
        assertSetting(block(bucket, "resource \"google_storage_bucket_iam_member\" \"reader\""), "member",
                "\"serviceAccount:${var.writer_email}\"");
        assertThat(all.split("resource \"google_storage_bucket_iam", -1)).as("two bucket grants").hasSize(3);
        assertThat(all).doesNotContain("\"Delete\"", "roles/storage.admin", "roles/storage.objectAdmin",
                "roles/storage.objectUser", "\"allUsers\"", "\"allAuthenticatedUsers\"");
        assertSetting(block(module("comply-stack"), "module \"raw_bucket\""), "writer_email",
                "module.iam.emails[\"ingestion\"]");
        assertThat(module("project-services")).contains("\"storage.googleapis.com\"");
        assertThat(module("iam")).doesNotContain("roles/storage.");
        assertSetting(bucket, "member", "\"serviceAccount:${var.writer_email}\"");
    }

    @Test
    @Tag("GCP-02")
    void GCP02_aSchedulerStartsTheSingleTaskIngestionJobEveryEightHours() throws IOException {
        String job = module("cloudrun-job");
        String schedule = module("scheduler");
        String stack = module("comply-stack");
        String ingestion = block(stack, "module \"ingestion_job\"");
        String trigger = block(stack, "module \"ingestion_schedule\"");

        assertSetting(job, "egress", "\"PRIVATE_RANGES_ONLY\"");
        assertThat(allTerraform()).doesNotContain("google_compute_router_nat", "google_compute_firewall",
                "ALL_TRAFFIC");
        assertThat(block(job, "variable \"image\"")).containsPattern(
                "(?m)^\\s*condition\\s*=\\s*can\\(regex\\(\"@sha256:\\[0-9a-f\\]\\{64\\}\\$\", var\\.image\\)\\)\\s*$");
        assertThat(schedule).contains("resource \"google_cloud_run_v2_job_iam_member\"");
        assertSetting(schedule, "name", "var.job_name");
        assertSetting(job, "task_count", "1");
        assertSetting(job, "parallelism", String.valueOf(INGESTION_PARALLELISM));
        assertSetting(job, "max_retries", "3");
        assertSetting(job, "timeout", "\"1800s\"");
        assertThat(job).contains("@sha256:[0-9a-f]{64}$");
        assertSetting(schedule, "schedule", "\"0 */8 * * *\"");
        assertSetting(schedule, "time_zone", "\"Etc/UTC\"");
        assertSetting(schedule, "role", "\"roles/run.invoker\"");
        assertThat(schedule).contains("oauth_token", "/jobs/${var.job_name}:run");
        assertSetting(ingestion, "service_account_email", "module.iam.emails[\"ingestion\"]");
        assertSetting(ingestion, "COMPLY_DB_USER", "\"comply_ingestion\"");
        assertSetting(ingestion, "COMPLY_RAW_BUCKET", "module.raw_bucket.name");
        assertSetting(ingestion, "COMPLY_DB_PASSWORD", "module.secrets.ids[\"comply-db-ingestion-credential\"]");
        assertSetting(trigger, "job_name", "module.ingestion_job.name");
        assertSetting(trigger, "service_account_email", "module.iam.emails[\"scheduler\"]");
        assertSetting(module("iam"), "scheduler", "[]");
        assertThat(module("project-services")).contains("\"cloudscheduler.googleapis.com\"");
        for (String name : List.of("dev", "prod")) {
            assertSetting(block(env(name), "module \"stack\""), "ingestion_image", "var.ingestion_image");
        }
    }

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_runLogAlertsCoverRepeatedFailuresStaleSourcesAndMissingRuns() throws IOException {
        String monitoring = module("monitoring");
        String failing = block(monitoring, "resource \"google_monitoring_alert_policy\" \"source_failing\"");
        String stale = block(monitoring, "resource \"google_monitoring_alert_policy\" \"source_stale\"");
        String absent = block(monitoring, "resource \"google_monitoring_alert_policy\" \"ingestion_absent\"");
        String completed = block(monitoring, "resource \"google_logging_metric\" \"ingestion_runs_completed\"");
        String runner = Files.readString(RepoPaths.platformRoot().resolve("comply-ingestion/src/main/java/io/github/"
                + "mjh5153/comply/runtime/ingestion/IngestionRunner.java"));

        assertThat(failing).contains("condition_matched_log", "jsonPayload.event=\\\"source_check_recorded\\\"",
                "jsonPayload.consecutive_failures>=2", "EXTRACT(jsonPayload.source_id)");
        assertThat(stale).contains("condition_matched_log", "jsonPayload.event=\\\"source_check_recorded\\\"",
                "jsonPayload.stale=true", "EXTRACT(jsonPayload.source_id)");
        assertThat(completed).contains("jsonPayload.event=\\\"ingestion_run_completed\\\"");
        assertThat(absent).contains("condition_absent",
                "logging.googleapis.com/user/${google_logging_metric.ingestion_runs_completed.name}");
        assertSetting(absent, "duration", "\"84600s\"");
        // The alerts match what the job actually logs.
        assertThat(runner).contains("\"source_check_recorded\"", "\"consecutive_failures\"", "\"stale\"",
                "\"source_id\"", "\"ingestion_run_completed\"");
    }

    /** Human decision 2026-11-23: a policy rejection is a security event and raises an alert. */
    @Test
    @Tag("OBS-28")
    void OBS28_aFetchRejectedByPolicyRaisesASecurityAlert() throws IOException {
        String monitoring = module("monitoring");
        String rejected = block(monitoring,
                "resource \"google_monitoring_alert_policy\" \"fetch_policy_rejected\"");
        String runner = Files.readString(RepoPaths.platformRoot().resolve("comply-ingestion/src/main/java/io/github/"
                + "mjh5153/comply/runtime/ingestion/IngestionRunner.java"));

        assertThat(rejected).contains("condition_matched_log", "jsonPayload.event=\\\"fetch_policy_rejected\\\"",
                "jsonPayload.security=true", "EXTRACT(jsonPayload.source_id)");
        assertThat(rejected).containsPattern("(?m)^\\s*notification_channels\\s*=\\s*var\\.notification_channels\\s*$");
        assertThat(runner).contains("\"fetch_policy_rejected\"", "\"security\"", "\"source_id\"");
    }

    @Test
    @Tag("GCP-03")
    @Tag("GCP-04")
    @Tag("REL-06")
    void GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter() throws IOException {
        String pubsub = module("pubsub");
        String stack = module("comply-stack");
        String topic = block(pubsub, "resource \"google_pubsub_topic\" \"commands\"");
        String dlq = block(pubsub, "resource \"google_pubsub_topic\" \"dlq\"");
        String worker = block(pubsub, "resource \"google_pubsub_subscription\" \"worker\"");
        String dlqOps = block(pubsub, "resource \"google_pubsub_subscription\" \"dlq_ops\"");
        String retry = block(worker, "retry_policy {");
        String deadLetter = block(worker, "dead_letter_policy {");
        String push = block(worker, "push_config {");

        assertSetting(topic, "name", "\"comply-scan-commands\"");
        assertSetting(dlq, "name", "\"comply-scan-commands-dlq\"");
        assertSetting(worker, "name", "\"comply-scan-commands-worker\"");
        assertSetting(worker, "ack_deadline_seconds", "60");
        assertSetting(retry, "minimum_backoff", "\"10s\"");
        assertSetting(retry, "maximum_backoff", "\"600s\"");
        assertSetting(deadLetter, "max_delivery_attempts", "5");
        assertSetting(deadLetter, "dead_letter_topic", "google_pubsub_topic.dlq.id");
        assertSetting(push, "push_endpoint", "var.push_endpoint");
        assertSetting(block(push, "oidc_token {"), "service_account_email", "var.push_service_account_email");
        assertSetting(dlqOps, "name", "\"comply-scan-commands-dlq-ops\"");
        assertSetting(dlqOps, "topic", "google_pubsub_topic.dlq.name");
        assertThat(dlqOps).as("the operator subscription pulls").doesNotContain("push_config");

        // The Pub/Sub service agent forwards to the DLQ and acknowledges on the main subscription.
        assertThat(pubsub).contains("service-${data.google_project.this.number}@gcp-sa-pubsub.iam.gserviceaccount.com");
        String agentPublishes = block(pubsub,
                "resource \"google_pubsub_topic_iam_member\" \"agent_publishes_dlq\"");
        assertSetting(agentPublishes, "role", "\"roles/pubsub.publisher\"");
        assertSetting(agentPublishes, "topic", "google_pubsub_topic.dlq.name");
        assertSetting(agentPublishes, "member", "local.pubsub_service_agent");
        String agentSubscribes = block(pubsub,
                "resource \"google_pubsub_subscription_iam_member\" \"agent_subscribes_worker\"");
        assertSetting(agentSubscribes, "role", "\"roles/pubsub.subscriber\"");
        assertSetting(agentSubscribes, "subscription", "google_pubsub_subscription.worker.name");
        assertSetting(agentSubscribes, "member", "local.pubsub_service_agent");
        // The subscription IAM member references the subscription, so the subscription must not depend on it back.
        assertThat(worker).as("the worker subscription must not depend on its own subscription IAM member")
                .doesNotContain("google_pubsub_subscription_iam_member.agent_subscribes_worker");
        String apiPublishes = block(pubsub,
                "resource \"google_pubsub_topic_iam_member\" \"publisher_publishes_commands\"");
        assertSetting(apiPublishes, "role", "\"roles/pubsub.publisher\"");
        assertSetting(apiPublishes, "topic", "google_pubsub_topic.commands.name");
        assertSetting(apiPublishes, "member", "\"serviceAccount:${var.publisher_service_account_email}\"");

        // The stack instantiates the module with the worker's URL, the scan identity and the API identity.
        String instance = block(stack, "module \"pubsub\"");
        assertSetting(instance, "source", "\"../pubsub\"");
        assertSetting(instance, "push_endpoint", "\"${module.scan_worker.uri}/internal/pubsub/scan-commands\"");
        assertSetting(instance, "push_service_account_email", "module.iam.emails[\"scan\"]");
        assertSetting(instance, "publisher_service_account_email", "module.iam.emails[\"api\"]");
        assertThat(module("project-services")).contains("\"pubsub.googleapis.com\"");
    }

    @Test
    @Tag("OBS-12")
    @Tag("OBS-19")
    void OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox() throws IOException {
        String stack = module("comply-stack");
        List<String> names = List.of("comply: scan command dead letters", "comply: scan command oldest unacked age",
                "comply: outbox oldest unpublished age");
        List<String> metrics = List.of("subscription/dead_letter_message_count",
                "subscription/oldest_unacked_message_age", "comply.outbox.oldest_unpublished_age");
        List<String> thresholds = List.of("dlq_alert_threshold", "unacked_age_alert_seconds",
                "outbox_age_alert_seconds");

        assertThat(stack.split("resource \"google_monitoring_alert_policy\"", -1)).as("three alert policies")
                .hasSize(4);
        Matcher policies = Pattern.compile("resource \"google_monitoring_alert_policy\" \"\\w+\"").matcher(stack);
        List<String> blocks = new java.util.ArrayList<>();
        while (policies.find()) {
            blocks.add(block(stack, policies.group()));
        }
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            Pattern displayName = Pattern.compile("(?m)^\\s*display_name\\s*=\\s*" + Pattern.quote("\"" + name + "\"")
                    + "\\s*$");
            List<String> matching = blocks.stream().filter(b -> displayName.matcher(b).find()).toList();
            assertThat(matching).as("alert policy %s", name).hasSize(1);
            String policy = matching.get(0);
            assertThat(policy).contains(metrics.get(i));
            assertSetting(policy, "threshold_value", "var." + thresholds.get(i));
            assertThat(policy).containsPattern(
                    "(?m)^\\s*notification_channels\\s*=\\s*var\\.notification_channels\\s*$");
            assertThat(block(stack, "variable \"" + thresholds.get(i) + "\"")).contains("default");
        }
    }

    @Test
    @Tag("SEC-05")
    void SEC05_noTenantBucketOrTenantPrefixGrantExists() throws IOException {
        String all = allTerraform();
        String raw = block(module("comply-stack"), "module \"raw_bucket\"");

        // One bucket exists (the raw evidence store); neither its name nor the module's name input is tenant, scan
        // or context shaped.
        assertThat(all.split("resource \"google_storage_bucket\" ", -1)).as("one bucket resource").hasSize(2);
        String bucket = block(all, "resource \"google_storage_bucket\" \"this\"");
        List<String> names = new java.util.ArrayList<>();
        for (String text : List.of(bucket, raw)) {
            Matcher m = Pattern.compile("(?m)^\\s*name\\s*=\\s*(.+)$").matcher(text);
            assertThat(m.find()).isTrue();
            names.add(m.group(1).toLowerCase(java.util.Locale.ROOT));
        }
        for (String name : names) {
            assertThat(name).doesNotContain("tenant", "scan", "context");
        }
        // The two bucket grants (create and read) both go to the ingestion writer; no scan-worker or API identity
        // reaches a bucket.
        assertThat(all.split("resource \"google_storage_bucket_iam_", -1)).as("two bucket grants").hasSize(3);
        assertThat(module("gcs-raw")).doesNotContainPattern("(?m)^\\s*member\\s*=\\s*+(?!\"serviceAccount:\\$\\{var\\.writer_email\\}\")");
        assertSetting(raw, "writer_email", "module.iam.emails[\"ingestion\"]");
        assertThat(raw).doesNotContain("emails[\"scan\"]", "emails[\"api\"]", "scan_worker", "module.api");
        assertThat(all).doesNotContain("google_storage_bucket_iam_binding", "google_storage_bucket_iam_policy");
        // No IAM condition anywhere, and nothing shaped like a tenant prefix.
        assertThat(all).doesNotContainPattern("(?m)^\\s*expression\\s*=");
        assertThat(all.toLowerCase(java.util.Locale.ROOT)).doesNotContain("tenant/", "startswith(\"tenant",
                "tenant_prefix");
    }

    @Test
    @Tag("FR-14")
    void FR14_theScanWorkerReadsTheTenantRefKeyFromSecretManager() throws Exception {
        String stack = module("comply-stack");
        assertThat(stack).containsPattern("\"comply-tenant-ref-key\"\\s*=\\s*\\[\"api\", \"scan\"\\]");
        String worker = block(stack, "module \"scan_worker\"");
        assertThat(worker).containsPattern(
                "COMPLY_TENANT_REF_KEY\\s*=\\s*module\\.secrets\\.ids\\[\"comply-tenant-ref-key\"\\]");
    }

    @Test
    @Tag("DATA-42")
    void DATA42_theDerivedStateCheckRunsDailyWithoutRetries() throws IOException {
        String stack = module("comply-stack");
        String job = block(stack, "resource \"google_cloud_scheduler_job\" \"derived_state_check\"");
        assertSetting(job, "name", "\"comply-derived-state-check\"");
        assertSetting(job, "schedule", "\"47 3 * * *\"");
        assertSetting(job, "time_zone", "\"Etc/UTC\"");
        assertSetting(job, "http_method", "\"POST\"");
        assertSetting(job, "uri", "\"${module.api.uri}/internal/derived-state/check\"");
        assertSetting(job, "service_account_email", "module.iam.emails[\"scheduler\"]");
        assertSetting(job, "audience", "var.scheduler_audience");
        assertSetting(block(job, "retry_config {"), "retry_count", "0");
    }

    @Test
    @Tag("SEC-01")
    @Tag("REL-06")
    @Tag("SCAN-23")
    void SEC01_REL06_SCAN23_eachServiceKnowsItsCallersFixedAudienceAndIdentity() throws IOException {
        String stack = module("comply-stack");
        assertSetting(block(stack, "variable \"scheduler_audience\""), "default", "\"comply-api-scheduler\"");
        assertSetting(block(stack, "variable \"push_audience\""), "default", "\"comply-scan-worker-push\"");

        // The API accepts the scheduler's fixed audience and knows the scheduler identity.
        String api = block(stack, "module \"api\"");
        assertSetting(api, "custom_audiences", "[var.scheduler_audience]");
        assertSetting(block(api, "env = {"), "COMPLY_SCHEDULER_AUDIENCE", "var.scheduler_audience");
        assertSetting(block(api, "env = {"), "COMPLY_SCHEDULER_EMAIL", "module.iam.emails[\"scheduler\"]");
        for (String job : List.of("outbox_drain", "disposition_run", "derived_state_check")) {
            String oidc = block(block(stack, "resource \"google_cloud_scheduler_job\" \"" + job + "\""),
                    "oidc_token {");
            assertSetting(oidc, "audience", "var.scheduler_audience");
            assertSetting(oidc, "service_account_email", "module.iam.emails[\"scheduler\"]");
        }

        // The worker accepts the push audience and knows the push identity.
        String worker = block(stack, "module \"scan_worker\"");
        assertSetting(worker, "custom_audiences", "[var.push_audience]");
        assertSetting(block(worker, "env = {"), "COMPLY_PUSH_AUDIENCE", "var.push_audience");
        assertSetting(block(worker, "env = {"), "COMPLY_PUSH_EMAIL", "module.iam.emails[\"scan\"]");
        assertSetting(block(stack, "module \"pubsub\""), "push_audience", "var.push_audience");
        assertSetting(block(stack, "module \"pubsub\""), "push_service_account_email", "module.iam.emails[\"scan\"]");
        String push = block(module("pubsub"), "oidc_token {");
        assertSetting(push, "audience", "var.push_audience");
        assertSetting(push, "service_account_email", "var.push_service_account_email");
        assertThat(Files.readString(TF.resolve("modules").resolve("pubsub").resolve("variables.tf")))
                .contains("variable \"push_audience\"");

        // The shared service module passes the list through.
        String run = module("cloudrun-service");
        assertThat(run).contains("variable \"custom_audiences\"");
        assertSetting(block(run, "resource \"google_cloud_run_v2_service\" \"this\""), "custom_audiences",
                "var.custom_audiences");

        // A service's own URL inside its own env would be a Terraform cycle (D1).
        assertThat(api).doesNotContain("module.api.uri");
        assertThat(worker).doesNotContain("module.scan_worker.uri");
    }

    @Test
    @Tag("DEC-IDP")
    @Tag("SEC-01")
    void DECIDP_SEC01_theApiVerifiesTenantTokensForItsOwnProject() throws IOException {
        String stack = module("comply-stack");
        String api = block(stack, "module \"api\"");
        assertSetting(block(api, "env = {"), "COMPLY_IDP_PROJECT_ID", "var.project_id");
        // Only the API signs in tenants.
        assertThat(block(stack, "module \"scan_worker\"")).doesNotContain("COMPLY_IDP_PROJECT_ID");
        assertThat(module("project-services")).contains("\"identitytoolkit.googleapis.com\"");
    }

    @Test
    @Tag("DEC-LOG-METRICS")
    @Tag("OBS-20")
    @Tag("OBS-21")
    @Tag("OBS-22")
    @Tag("OBS-23")
    @Tag("OBS-24")
    @Tag("AC-17")
    void DECLOGMETRICS_OBS20_OBS21_OBS22_OBS23_OBS24_AC17_alertsAreBuiltOnLogMetrics() throws IOException {
        String ops = module("operations-monitoring");
        String stack = module("comply-stack");

        String wiring = block(stack, "module \"operations_monitoring\"");
        assertSetting(wiring, "source", "\"../operations-monitoring\"");
        assertSetting(wiring, "notification_channels", "var.notification_channels");

        // Log-based metrics: the only metrics pipeline (DEC-LOG-METRICS).
        String duration = block(ops, "resource \"google_logging_metric\" \"scan_duration\"");
        assertSetting(duration, "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"scan_completed\\\" AND jsonPayload.outcome=\\\"COMPLETED\\\"\"");
        assertSetting(duration, "value_extractor", "\"EXTRACT(jsonPayload.duration_ms)\"");
        String scans = block(ops, "resource \"google_logging_metric\" \"scans_terminal\"");
        assertSetting(scans, "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"scan_completed\\\"\"");
        assertThat(scans).contains("outcome = \"EXTRACT(jsonPayload.outcome)\"");
        String pool = block(ops, "resource \"google_logging_metric\" \"db_pool_usage\"");
        assertSetting(pool, "value_extractor", "\"EXTRACT(jsonPayload.usage_pct)\"");
        assertThat(pool).contains("pool = \"EXTRACT(jsonPayload.pool)\"");
        assertSetting(block(ops, "resource \"google_logging_metric\" \"model_throttled\""), "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"model_throttled\\\"\"");
        assertSetting(block(ops, "resource \"google_logging_metric\" \"scans_over_budget\""), "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"scan_completed\\\" AND jsonPayload.over_budget=true\"");

        // OBS-20: p95 accept-to-COMPLETED above 30 s for 15 minutes.
        String latency = block(ops, "resource \"google_monitoring_alert_policy\" \"scan_latency_p95\"");
        assertSetting(latency, "threshold_value", "30000");
        assertSetting(latency, "duration", "\"900s\"");
        assertSetting(latency, "per_series_aligner", "\"ALIGN_PERCENTILE_95\"");
        // OBS-21: failed (FAILED_PERMANENT or EXPIRED) over all terminal scans above 1 % over 15 minutes.
        String failures = block(ops, "resource \"google_monitoring_alert_policy\" \"scan_failure_rate\"");
        assertThat(failures).contains("metric.label.outcome = one_of(\\\"FAILED_PERMANENT\\\", \\\"EXPIRED\\\")");
        assertThat(failures).contains("denominator_filter");
        assertSetting(failures, "threshold_value", "0.01");
        assertSetting(failures, "alignment_period", "\"900s\"");
        // OBS-22: any pool above 80 % for 5 minutes.
        String pools = block(ops, "resource \"google_monitoring_alert_policy\" \"db_pool_usage\"");
        assertSetting(pools, "threshold_value", "80");
        assertSetting(pools, "duration", "\"300s\"");
        // OBS-23: throttling in every minute for 5 minutes.
        String throttled = block(ops, "resource \"google_monitoring_alert_policy\" \"model_throttled\"");
        assertSetting(throttled, "threshold_value", "0");
        assertSetting(throttled, "duration", "\"300s\"");
        assertSetting(throttled, "alignment_period", "\"60s\"");
        // OBS-24: any over-budget scan in an hour.
        String budget = block(ops, "resource \"google_monitoring_alert_policy\" \"scan_over_budget\"");
        assertSetting(budget, "threshold_value", "0");
        assertSetting(budget, "alignment_period", "\"3600s\"");

        // AC-17: every policy links the runbook.
        Matcher policies = Pattern.compile("resource \"google_monitoring_alert_policy\" \"(\\w+)\"").matcher(ops);
        int count = 0;
        while (policies.find()) {
            count++;
            String policy = block(ops, policies.group());
            assertThat(block(policy, "documentation {")).as(policies.group(1)).contains("${var.runbook_url}#");
        }
        assertThat(count).isEqualTo(5);

        // One dashboard with the seven tiles of section 5.3.
        String dashboard = block(ops, "resource \"google_monitoring_dashboard\" \"operations\"");
        assertThat(dashboard).contains("\"Scan latency p50 and p95\"", "\"Scan failure rate\"", "\"DB pool usage\"",
                "\"Model throttling\"", "\"Cost per scan\"", "\"Catalog age\"", "\"Outbox age\"");
    }
}
