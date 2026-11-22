package io.github.mjh5153.comply.ingestion.domain;

/** The recorded result of one check. FAILED is a finished outcome for the day (DEC-ACK). */
public enum CheckOutcome {
    UNCHANGED,
    CHANGED_STORED,
    FAILED
}
