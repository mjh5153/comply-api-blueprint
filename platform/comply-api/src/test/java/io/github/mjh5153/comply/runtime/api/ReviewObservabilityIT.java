package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.runtime.api.observability.ReviewGauges;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureObservability
@ExtendWith(OutputCaptureExtension.class)
@Implements({"OBS-08"})
class ReviewObservabilityIT {
    static final ObjectMapper JSON = new ObjectMapper();
    static final ReviewSeeds SEEDS = new ReviewSeeds(ApiTestDatabase.DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Probe {
        static final List<Map<String, String>> REVIEW_SPANS = new CopyOnWriteArrayList<>();

        @Bean
        ObservationHandler<Observation.Context> reviewSpanRecorder() {
            return new ObservationHandler<>() {
                @Override
                public boolean supportsContext(Observation.Context context) {
                    return "comply.review".equals(context.getName());
                }

                @Override
                public void onStop(Observation.Context context) {
                    Map<String, String> keys = new LinkedHashMap<>();
                    context.getAllKeyValues().forEach(kv -> keys.put(kv.getKey(), kv.getValue()));
                    REVIEW_SPANS.add(keys);
                }
            };
        }
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    MeterRegistry meters;

    @Autowired
    ReviewGauges gauges;

    int post(UUID draft, String action, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + draft + "/" + action, HttpMethod.POST,
                new HttpEntity<>(null, headers), String.class).getStatusCode().value();
    }

    static List<JsonNode> reviewLines(CapturedOutput output, int from) throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                JsonNode json = JSON.readTree(line);
                if ("review_action".equals(json.path("event").asText())) {
                    lines.add(json);
                }
            }
        }
        return lines;
    }

    @Test
    @Tag("OBS-08")
    void OBS08_draftAgeAndPublicationLagGaugesAndOneReviewActionLogPerAction(CapturedOutput output) throws Exception {
        String reviewer = TestTenantAuthenticator.tokenFor(OPERATOR, "obs-reviewer-secret-subject", "CATALOG_REVIEWER");
        String publisher = TestTenantAuthenticator.tokenFor(OPERATOR, "obs-publisher", "CATALOG_PUBLISHER");
        // Test-only seeds: the waiting draft is one hour old and the draft to publish is two hours old.
        UUID waiting = SEEDS.nistDraftCreatedSecondsAgo(3600).draftId();
        UUID draft = SEEDS.nistDraftCreatedSecondsAgo(7200).draftId();
        int from = output.getOut().length();
        Probe.REVIEW_SPANS.clear();

        assertThat(List.of(post(draft, "validate", reviewer), post(draft, "approve", reviewer),
                post(draft, "publish", publisher), post(draft, "publish", publisher))).containsExactly(200, 200, 200, 409);

        await().atMost(Duration.ofSeconds(5)).until(() -> reviewLines(output, from).size() == 4);
        List<JsonNode> lines = reviewLines(output, from);
        assertThat(lines).extracting(l -> l.path("review_action").asText() + ":" + l.path("outcome").asText())
                .containsExactly("VALIDATE:SUCCEEDED", "APPROVE:SUCCEEDED", "PUBLISH:SUCCEEDED", "PUBLISH:ILLEGAL_TRANSITION");
        for (JsonNode line : lines) {
            assertThat(line.path("draft_id").asText()).isEqualTo(draft.toString());
            assertThat(line.path("subject_ref").asText()).matches("sr_[0-9a-f]{32}");
            assertThat(line.has("duration_ms")).isTrue();
        }
        assertThat(output.getOut().substring(from)).doesNotContain("obs-reviewer-secret-subject");
        assertThat(Probe.REVIEW_SPANS).hasSize(4)
                .allSatisfy(span -> assertThat(span.keySet()).containsExactly("outcome"));

        gauges.refresh();
        Gauge age = meters.get("comply.review.draft.age").tag("status", "draft_parsed").gauge();
        assertThat(age.value()).isGreaterThan(0.0).isBetween(3000.0, 7200.0);
        assertThat(meters.get("comply.review.publication.lag").gauge().value()).isGreaterThan(0.0)
                .isBetween(6000.0, 8000.0);
        assertThat(meters.find("comply.review.draft.age").gauges()).extracting(g -> g.getId().getTag("status"))
                .containsExactlyInAnyOrder("draft_parsed", "validated", "human_approved");
        assertThat(waiting).isNotNull();
    }
}
