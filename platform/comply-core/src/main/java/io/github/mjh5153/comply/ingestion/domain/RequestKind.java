package io.github.mjh5153.comply.ingestion.domain;

/** DIRECT fetches the URI. ECFR_VERSIONED first reads the eCFR versions URI, then the dated full-content URI (FR-02). */
public enum RequestKind {
    DIRECT,
    ECFR_VERSIONED
}
