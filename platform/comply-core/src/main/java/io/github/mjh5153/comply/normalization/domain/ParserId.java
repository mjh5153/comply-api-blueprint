package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Arrays;
import java.util.Optional;

/**
 * One parser per source format, never a universal one (ARCH-10). The wire name is the registry's {@code parser:}
 * value. The version is bumped whenever the parser's or its builder's output changes, including the eCFR rule table.
 */
@Implements({"ARCH-10", "ING-18"})
public enum ParserId {
    OSCAL_CATALOG_JSON("oscal-catalog-json", 1),
    ECFR_FULL_XML("ecfr-full-xml", 1);

    private final String wireName;
    private final ParserVersion currentVersion;

    ParserId(String wireName, int currentVersion) {
        this.wireName = wireName;
        this.currentVersion = new ParserVersion(currentVersion);
    }

    public String wireName() {
        return wireName;
    }

    public ParserVersion currentVersion() {
        return currentVersion;
    }

    public static Optional<ParserId> fromWire(String wireName) {
        return Arrays.stream(values()).filter(id -> id.wireName.equals(wireName)).findFirst();
    }
}
