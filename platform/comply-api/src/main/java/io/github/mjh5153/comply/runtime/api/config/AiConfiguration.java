package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.VertexHttpTransport;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAgentRecordRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcEvidenceReader;
import io.github.mjh5153.comply.adapters.jdbc.JdbcFactCatalog;
import io.github.mjh5153.comply.adapters.jdbc.JdbcProposalDecisionRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcProposalRepository;
import io.github.mjh5153.comply.adapters.vertex.AdcBearer;
import io.github.mjh5153.comply.adapters.vertex.ThrottleLoggingModelGateway;
import io.github.mjh5153.comply.adapters.vertex.UnconfiguredModelGateway;
import io.github.mjh5153.comply.adapters.vertex.VertexModelGateway;
import io.github.mjh5153.comply.inference.application.AgentWorkflow;
import io.github.mjh5153.comply.inference.application.port.AgentTelemetry;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.RunBudget;
import io.github.mjh5153.comply.review.application.ProposalReviewService;
import io.github.mjh5153.comply.runtime.api.observability.MicrometerAgentTelemetry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/** The agent workflow and proposal review. A blank Vertex project fails every run closed with MODEL_ERROR. */
@Configuration(proxyBeanMethods = false)
@Implements({"FR-06", "NG-05", "GCP-07", "AGT-25", "OBS-16", "OBS-23"})
public class AiConfiguration {
    @Bean
    ModelGateway modelGateway(@Value("${comply.ai.vertex.project:}") String project,
            @Value("${comply.ai.vertex.location:}") String location,
            @Value("${comply.ai.vertex.timeout:PT30S}") Duration timeout) {
        if (project.isBlank() || location.isBlank()) {
            return new ThrottleLoggingModelGateway(new UnconfiguredModelGateway(), "unconfigured");
        }
        return new ThrottleLoggingModelGateway(new VertexModelGateway(VertexHttpTransport.forLocation(location, timeout),
                new AdcBearer(), project, location), location);
    }

    @Bean
    AgentTelemetry agentTelemetry(ObservationRegistry observations, MeterRegistry meters) {
        return new MicrometerAgentTelemetry(observations, meters);
    }

    /** The fact catalog is read once here, so the migrations must have run first. */
    @Bean
    @DependsOn("flywayInitializer")
    AgentWorkflow agentWorkflow(JdbcEvidenceReader evidence, JdbcAgentRecordRepository records,
            JdbcProposalRepository proposals, ModelGateway model, AgentTelemetry telemetry, JdbcFactCatalog facts,
            @Value("${comply.ai.vertex.model-id:}") String modelId, CostModel costModel) {
        return new AgentWorkflow(evidence, records, proposals, model, new JacksonStageCodec(), telemetry,
                facts.facts(), modelId.isBlank() ? "unconfigured" : modelId, costModel,
                RunBudget.DEFAULT, Clock.systemUTC());
    }

    /** The one cost model (decision 8): token rates and the runtime rate, from configuration (OBS-14, OBS-16). */
    @Bean
    CostModel costModel(@Value("${comply.ai.cost.input-micros-per-1k:300}") long inputMicros,
            @Value("${comply.ai.cost.output-micros-per-1k:2500}") long outputMicros,
            @Value("${comply.cost.runtime-micros-per-second:30}") long runtimeMicros) {
        return new CostModel(inputMicros, outputMicros, runtimeMicros);
    }

    @Bean
    ProposalReviewService proposalReviewService(JdbcProposalDecisionRepository proposals) {
        return new ProposalReviewService(proposals, Clock.systemUTC());
    }
}
