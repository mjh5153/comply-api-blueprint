package io.github.mjh5153.comply.inference.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.AgentRecordRepository;
import io.github.mjh5153.comply.inference.application.port.AgentTelemetry;
import io.github.mjh5153.comply.inference.application.port.ProposalRepository;
import io.github.mjh5153.comply.inference.domain.Boundary;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.PolicyDecision;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.inference.domain.ToolName;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** The only tools a run has. The workflow calls them; the model never chooses one (AGT-08, ADR-009). */
@Implements({"AGT-03", "AGT-13", "AGT-15", "AGT-25", "AGT-26", "AGT-27", "INV-18", "ARCH-16"})
public final class ToolGateway {
    public static final int MAX_EXCERPT_CHARS = 4000;
    public static final int MAX_DEFINED_TERMS = 5;
    private final AgentRecordRepository records;
    private final ProposalRepository proposals;
    private final AgentTelemetry telemetry;
    private final Clock clock;

    public ToolGateway(AgentRecordRepository records, ProposalRepository proposals, AgentTelemetry telemetry,
            Clock clock) {
        this.records = Objects.requireNonNull(records, "records");
        this.proposals = Objects.requireNonNull(proposals, "proposals");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public EvidenceUnit readNormalizedRecord(RunContext run, String locator) {
        EvidenceUnit unit = inRun(run, ToolName.READ_NORMALIZED_RECORD, locator);
        record(run, ToolName.READ_NORMALIZED_RECORD, locator, PolicyDecision.ALLOWED, 1);
        return unit;
    }

    public String readEvidenceExcerpt(RunContext run, String locator) {
        String body = inRun(run, ToolName.READ_EVIDENCE_EXCERPT, locator).bodyJson();
        record(run, ToolName.READ_EVIDENCE_EXCERPT, locator, PolicyDecision.ALLOWED, 1);
        return body.length() <= MAX_EXCERPT_CHARS ? body : body.substring(0, MAX_EXCERPT_CHARS);
    }

    public List<EvidenceUnit> readDefinedTerms(RunContext run, String locator) {
        inRun(run, ToolName.READ_DEFINED_TERMS, locator);
        List<EvidenceUnit> terms = run.draft().units().stream().filter(u -> u.kind().equals("DEFINITION"))
                .limit(MAX_DEFINED_TERMS).toList();
        record(run, ToolName.READ_DEFINED_TERMS, locator, PolicyDecision.ALLOWED, terms.size());
        return terms;
    }

    /** The published body of the same locator, for change impact; empty before first publication. */
    public Optional<String> searchPublishedCatalog(RunContext run, String locator) {
        inRun(run, ToolName.SEARCH_PUBLISHED_CATALOG, locator);
        Optional<String> body = Optional.ofNullable(run.draft().publishedBodies().get(locator));
        record(run, ToolName.SEARCH_PUBLISHED_CATALOG, locator, PolicyDecision.ALLOWED, body.isPresent() ? 1 : 0);
        return body;
    }

    /**
     * The only write-like tool: stage gated proposals and move the draft to DRAFT_AI_PROPOSED atomically. An empty
     * list stages nothing and leaves the draft where it is. False when the draft moved underneath the run.
     */
    public boolean stageRuleProposals(RunContext run, List<StagedProposal> staged) {
        String argument = staged.stream().map(p -> p.bodyHash().value()).collect(Collectors.joining(","));
        boolean moved = staged.isEmpty() || proposals.stageAll(run.draft().draftId(), run.draft().version(),
                run.agentRunId(), staged, RecordedInstant.now(clock));
        record(run, ToolName.STAGE_RULE_PROPOSAL, argument, moved ? PolicyDecision.ALLOWED : PolicyDecision.DENIED,
                moved ? staged.size() : 0);
        return moved;
    }

    private EvidenceUnit inRun(RunContext run, ToolName tool, String locator) {
        Optional<EvidenceUnit> unit = run.draft().unit(locator);
        if (unit.isEmpty()) {
            record(run, tool, locator, PolicyDecision.DENIED, 0);
            throw new FailClosed(FailReason.TOOL_DENIED);
        }
        return unit.get();
    }

    private void record(RunContext run, ToolName tool, String argument, PolicyDecision decision, int count) {
        ContentHash argumentHash = ContentHash.of((tool.name() + "\n" + argument).getBytes(StandardCharsets.UTF_8));
        records.tool(new ToolInvocation(UUID.randomUUID(), run.agentRunId(), tool, argumentHash, decision, count,
                RecordedInstant.now(clock)));
        telemetry.boundary(new BoundaryEvent(Boundary.TOOL_CALL, run.agentRunId(), run.draft().draftId(), null, null,
                argumentHash, null, 0, 0, decision.name().toLowerCase(Locale.ROOT),
                decision == PolicyDecision.DENIED ? FailReason.TOOL_DENIED : null));
    }
}
