package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.time.LocalDate;
import java.util.Locale;
import java.util.regex.Pattern;

/** {@code catalog_<yyyy>_<mm>_<dd>_<n>}: the UTC publication date and that day's sequence, n >= 1 (spec §3). */
@Implements({"NORM-17", "INV-01"})
public record CatalogVersionId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^catalog_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*$");

    public CatalogVersionId {
        if (value == null || value.length() > 64 || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("catalog version id must match " + FORMAT.pattern());
        }
    }

    public static CatalogVersionId of(String value) {
        return new CatalogVersionId(value);
    }

    public static CatalogVersionId on(LocalDate day, int sequence) {
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
        return new CatalogVersionId(String.format(Locale.ROOT, "catalog_%04d_%02d_%02d_%d",
                day.getYear(), day.getMonthValue(), day.getDayOfMonth(), sequence));
    }
}
