package io.github.mjh5153.comply.adapters.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.RunContext;
import io.github.mjh5153.comply.inference.application.ToolGateway;
import io.github.mjh5153.comply.inference.domain.Boundary;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.PolicyDecision;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.inference.domain.ToolName;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-03", "AGT-13", "AGT-15", "AGT-25", "AGT-26", "AGT-27", "INV-18", "ARCH-16"})
class ToolGatewayTest {
    final AgentFakes.Records records = new AgentFakes.Records();
    final AgentFakes.Proposals proposals = new AgentFakes.Proposals();
    final AgentFakes.Telemetry telemetry = new AgentFakes.Telemetry();
    final ToolGateway tools = new ToolGateway(records, proposals, telemetry,
            Clock.fixed(AgentFakes.T0, ZoneOffset.UTC));
    final RunContext run = new RunContext(AgentFakes.RUN, AgentFakes.hipaaDraft());

    @Test
    @Tag("AGT-03")
    @Tag("AGT-26")
    @Tag("INV-18")
    void AGT03_AGT26_INV18_readToolsReturnOnlyTheContextRunAndRecordEveryCall() {
        assertThat(tools.readNormalizedRecord(run, "ecfr:45/164.104").locator()).isEqualTo("ecfr:45/164.104");
        assertThat(tools.readEvidenceExcerpt(run, "ecfr:45/164.104")).hasSizeLessThanOrEqualTo(4000);
        assertThat(tools.readDefinedTerms(run, "ecfr:45/164.104")).extracting(EvidenceUnit::kind)
                .containsOnly("DEFINITION");
        assertThat(tools.searchPublishedCatalog(run, "ecfr:45/164.104")).isEmpty();
        assertThat(records.tools).extracting(ToolInvocation::tool).containsExactly(ToolName.READ_NORMALIZED_RECORD,
                ToolName.READ_EVIDENCE_EXCERPT, ToolName.READ_DEFINED_TERMS, ToolName.SEARCH_PUBLISHED_CATALOG);
        assertThat(records.tools).extracting(ToolInvocation::decision).containsOnly(PolicyDecision.ALLOWED);
        assertThat(records.tools).extracting(ToolInvocation::agentRunId).containsOnly(AgentFakes.RUN);
        assertThat(telemetry.boundaries).hasSize(4).extracting(BoundaryEvent::boundary).containsOnly(Boundary.TOOL_CALL);
    }

    @Test
    @Tag("AGT-26")
    @Tag("INV-18")
    void AGT26_INV18_aLocatorOutsideTheRunIsDeniedAndRecorded() {
        assertThatThrownBy(() -> tools.readNormalizedRecord(run, "nist:ac-1")).isInstanceOf(FailClosed.class)
                .extracting("reason").isEqualTo(FailReason.TOOL_DENIED);
        assertThat(records.tools).singleElement().satisfies(t -> {
            assertThat(t.decision()).isEqualTo(PolicyDecision.DENIED);
            assertThat(t.resultCount()).isZero();
            assertThat(t.argumentHash())
                    .isEqualTo(ContentHash.of("READ_NORMALIZED_RECORD\nnist:ac-1".getBytes(StandardCharsets.UTF_8)));
        });
    }

    @Test
    @Tag("AGT-13")
    @Tag("AGT-27")
    void AGT13_AGT27_theOnlyWriteLikeToolStagesProposals() {
        List<String> writes = Arrays.stream(ToolGateway.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .map(Method::getName)
                .filter(n -> !n.startsWith("read") && !n.startsWith("search"))
                .toList();
        assertThat(writes).containsExactly("stageRuleProposals");
        assertThat(tools.stageRuleProposals(run, List.of())).isTrue();
        assertThat(proposals.draftState).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(records.tools).extracting(ToolInvocation::tool).containsExactly(ToolName.STAGE_RULE_PROPOSAL);
    }

    @Test
    @Tag("AGT-15")
    @Tag("ARCH-16")
    @Tag("AGT-25")
    void AGT15_ARCH16_AGT25_toolsTakeNoTenantCredentialOrNetworkParameter() {
        Set<Class<?>> allowed = Set.of(RunContext.class, String.class, List.class);
        for (Method m : ToolGateway.class.getDeclaredMethods()) {
            if (Modifier.isPublic(m.getModifiers())) {
                assertThat(m.getParameterTypes()).as(m.getName()).allMatch(allowed::contains);
            }
        }
        assertThat(Arrays.stream(ToolGateway.class.getDeclaredFields()).map(f -> f.getType().getName()))
                .noneMatch(n -> n.contains("Tenant") || n.contains("Credential") || n.startsWith("java.net")
                        || n.contains("DataSource") || n.contains("Publication") || n.contains("ModelGateway"));
        assertThat(Arrays.stream(RunContext.class.getRecordComponents()).map(RecordComponent::getType))
                .containsExactly(UUID.class, DraftContext.class);
    }
}
