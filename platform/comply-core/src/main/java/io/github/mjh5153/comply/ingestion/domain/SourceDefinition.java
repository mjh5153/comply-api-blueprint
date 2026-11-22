package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A reviewed registry entry (FR-01, ING-01). Every request URI, and every dated content URI a template can produce,
 * must be permitted by the source's allow rule, so adding or widening a source is always a reviewed change (SEC-10).
 */
@Implements({"FR-01", "ING-01", "SEC-10"})
public record SourceDefinition(SourceId sourceId, String authority, boolean enabled, String owner, Duration cadence,
        Duration freshnessPolicy, License license, String parser, int maxRequestsPerMinute, List<String> mimeTypes,
        AllowRule allow, List<SourceRequest> requests) {
    private static final Pattern TOKEN = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    private static final Pattern MIME = Pattern.compile("^[a-z]+/[a-z0-9.+-]+$");

    public SourceDefinition {
        Objects.requireNonNull(sourceId, "sourceId");
        requireToken("authority", authority);
        requireToken("owner", owner);
        requireToken("parser", parser);
        Objects.requireNonNull(license, "license");
        Objects.requireNonNull(allow, "allow");
        if (cadence == null || cadence.isNegative() || cadence.isZero()) {
            throw new IllegalArgumentException("cadence must be a positive duration");
        }
        if (freshnessPolicy == null || freshnessPolicy.compareTo(cadence) < 0) {
            throw new IllegalArgumentException("freshnessPolicy must be at least the cadence");
        }
        if (maxRequestsPerMinute < 1 || maxRequestsPerMinute > 60) {
            throw new IllegalArgumentException("maxRequestsPerMinute must be between 1 and 60");
        }
        mimeTypes = List.copyOf(Objects.requireNonNull(mimeTypes, "mimeTypes"));
        if (mimeTypes.isEmpty() || !mimeTypes.stream().allMatch(m -> MIME.matcher(m).matches())) {
            throw new IllegalArgumentException("mimeTypes must be a non-empty list of lowercase type/subtype values");
        }
        requests = List.copyOf(Objects.requireNonNull(requests, "requests"));
        if (requests.isEmpty()) {
            throw new IllegalArgumentException("source " + sourceId.value() + " has no requests");
        }
        Set<String> keys = new HashSet<>();
        for (SourceRequest request : requests) {
            if (!keys.add(request.key())) {
                throw new IllegalArgumentException("duplicate request key " + request.key());
            }
            if (!allow.permits(request.uri())) {
                throw new IllegalArgumentException("request " + request.key() + " is not permitted by the allow rule");
            }
            if (request.kind() == RequestKind.ECFR_VERSIONED
                    && !allow.permits(request.contentUri(SourceRequest.SAMPLE_DATE))) {
                throw new IllegalArgumentException("content template of " + request.key() + " is not permitted");
            }
        }
    }

    private static void requireToken(String field, String value) {
        if (value == null || !TOKEN.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must match " + TOKEN.pattern());
        }
    }
}
