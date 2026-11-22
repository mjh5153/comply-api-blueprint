package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One fixed request of a source. For ECFR_VERSIONED, {@code uri} is the versions endpoint and {@code contentTemplate}
 * is the full-content URI with a {@code {date}} placeholder; DIRECT requests have no template.
 */
@Implements({"FR-01", "ING-01"})
public record SourceRequest(String key, RequestKind kind, URI uri, String contentTemplate) {
    private static final Pattern KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    static final LocalDate SAMPLE_DATE = LocalDate.of(2000, 1, 1);

    public SourceRequest {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("request key must match " + KEY.pattern());
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(uri, "uri");
        if (kind == RequestKind.DIRECT && contentTemplate != null) {
            throw new IllegalArgumentException("DIRECT request " + key + " must not have a contentTemplate");
        }
        if (kind == RequestKind.ECFR_VERSIONED
                && (contentTemplate == null || !contentTemplate.contains("{date}"))) {
            throw new IllegalArgumentException("ECFR_VERSIONED request " + key + " needs a contentTemplate with {date}");
        }
    }

    /** The dated full-content URI. Only valid for ECFR_VERSIONED requests. */
    public URI contentUri(LocalDate date) {
        if (kind != RequestKind.ECFR_VERSIONED) {
            throw new IllegalStateException("request " + key + " has no content template");
        }
        return URI.create(contentTemplate.replace("{date}", date.toString()));
    }
}
