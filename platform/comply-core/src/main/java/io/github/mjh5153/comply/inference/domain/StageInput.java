package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The typed input of each stage. Every field is untrusted data rendered as labelled JSON (ARCH-17). */
@Implements({"AGT-23", "NORM-11"})
public sealed interface StageInput {
    record ImpactInput(List<EvidenceUnit> units, Map<String, String> publishedBodies) implements StageInput {
        public ImpactInput {
            units = List.copyOf(units);
            publishedBodies = Map.copyOf(publishedBodies);
        }
    }

    record ProposalInput(EvidenceUnit unit, List<EvidenceUnit> definitions, List<FactDefinition> facts,
            List<VerifierFinding> priorFindings) implements StageInput {
        public ProposalInput {
            Objects.requireNonNull(unit, "unit");
            definitions = List.copyOf(definitions);
            facts = List.copyOf(facts);
            priorFindings = List.copyOf(priorFindings);
        }
    }

    record VerifierInput(VerifierView proposal, EvidenceUnit unit, List<EvidenceUnit> definitions)
            implements StageInput {
        public VerifierInput {
            Objects.requireNonNull(proposal, "proposal");
            Objects.requireNonNull(unit, "unit");
            definitions = List.copyOf(definitions);
        }
    }
}
