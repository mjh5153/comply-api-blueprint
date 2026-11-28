package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;

/** P4a has no scan options; the canonical form is versioned so later options change the fingerprint. */
@Implements({"SCAN-11"})
public record ScanOptions() {
    private static final ScanOptions NONE = new ScanOptions();

    public static ScanOptions none() {
        return NONE;
    }

    public String canonical() {
        return "options/1{}";
    }

    public ContentHash hash() {
        return ContentHash.of(canonical().getBytes(StandardCharsets.UTF_8));
    }
}
