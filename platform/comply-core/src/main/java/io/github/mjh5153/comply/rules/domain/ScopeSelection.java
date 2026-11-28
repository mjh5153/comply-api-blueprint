package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/** DEC-SCOPE-SEL: regulation-prefix selection. Never UNKNOWN. */
@Implements({"DEC-SCOPE-SEL", "CTX-03"})
public record ScopeSelection(List<String> included, List<String> excluded) {
    private static final String BOUNDARY = ":./-(";

    public ScopeSelection {
        included = List.copyOf(included);
        excluded = List.copyOf(excluded);
    }

    public boolean selects(String locator) {
        return included.stream().anyMatch(p -> under(locator, p)) && excluded.stream().noneMatch(p -> under(locator, p));
    }

    static boolean under(String locator, String prefix) {
        if (locator.equals(prefix)) {
            return true;
        }
        if (!locator.startsWith(prefix) || prefix.isEmpty()) {
            return false;
        }
        return BOUNDARY.indexOf(prefix.charAt(prefix.length() - 1)) >= 0
                || BOUNDARY.indexOf(locator.charAt(prefix.length())) >= 0;
    }
}
