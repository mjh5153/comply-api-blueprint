package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

/** Report lines in execution order (spec 5.6). */
@Implements({"DATA-15", "DATA-26"})
public enum DisposalStep {
    RESULTS, EXPLANATIONS, SCANS, CONTEXT_AND_SCOPE, USAGE, CACHES, EXPORTS, SHARED_EVIDENCE, AUDIT, BACKUPS;

    public String reportName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
