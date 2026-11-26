package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.util.regex.Pattern;

/** {@code ruleset_<yyyy>_<mm>_<dd>_<n>}: always the same date and n as the catalog version it binds. */
@Implements({"NORM-17", "INV-01"})
public record RulesetVersionId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^ruleset_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*$");

    public RulesetVersionId {
        if (value == null || value.length() > 64 || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("ruleset version id must match " + FORMAT.pattern());
        }
    }

    public static RulesetVersionId of(String value) {
        return new RulesetVersionId(value);
    }

    public static RulesetVersionId boundTo(CatalogVersionId catalog) {
        return new RulesetVersionId("ruleset_" + catalog.value().substring("catalog_".length()));
    }
}
