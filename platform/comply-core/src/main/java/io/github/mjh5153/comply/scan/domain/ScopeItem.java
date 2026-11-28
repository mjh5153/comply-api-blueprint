package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.regex.Pattern;

/** One legal entity, system, dataset, process or location the organization includes in or excludes from a scope. */
@Implements({"CTX-03"})
public record ScopeItem(ScopeKind kind, String ref, boolean included, String reason) {
    private static final Pattern REF = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}$");

    public ScopeItem {
        Objects.requireNonNull(kind, "kind");
        if (ref == null || !REF.matcher(ref).matches()) {
            throw new IllegalArgumentException("ref is not a valid item reference");
        }
        ScanText.storable(reason, "reason");
        if (reason.isEmpty() || reason.length() > 500) {
            throw new IllegalArgumentException("reason must be 1 to 500 characters");
        }
    }
}
