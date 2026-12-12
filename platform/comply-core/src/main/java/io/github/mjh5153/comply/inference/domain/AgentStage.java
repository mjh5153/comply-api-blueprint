package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"AGT-23", "OBS-14"})
public enum AgentStage {
    CHANGE_IMPACT("change_impact", "change-impact.v2"),
    RULE_PROPOSAL("rule_proposal", "rule-proposal.v2"),
    VERIFIER("verifier", "verifier.v2");

    private final String metricName;
    private final String promptVersion;

    AgentStage(String metricName, String promptVersion) {
        this.metricName = metricName;
        this.promptVersion = promptVersion;
    }

    public String metricName() {
        return metricName;
    }

    public String promptVersion() {
        return promptVersion;
    }
}
