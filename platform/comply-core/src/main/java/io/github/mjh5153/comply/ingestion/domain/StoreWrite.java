package io.github.mjh5153.comply.ingestion.domain;

/** Result of a create-only store write. ALREADY_PRESENT is a success: the same key means the same bytes (ING-13). */
public enum StoreWrite {
    CREATED,
    ALREADY_PRESENT
}
