package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** W3C trace context, version 00 only (GCP-12). */
@Implements({"GCP-12"})
public final class Traceparents {
    public static final Pattern FORMAT = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$");

    private Traceparents() {
    }

    public static boolean valid(String traceparent) {
        return traceparent != null && FORMAT.matcher(traceparent).matches();
    }

    public static String traceId(String traceparent) {
        Matcher m = traceparent == null ? null : FORMAT.matcher(traceparent);
        if (m == null || !m.matches()) {
            throw new IllegalArgumentException("not a traceparent");
        }
        return m.group(1);
    }

    public static Optional<String> current(Tracer tracer) {
        Span span = tracer.currentSpan();
        if (span == null) {
            return Optional.empty();
        }
        TraceContext context = span.context();
        String flags = Boolean.TRUE.equals(context.sampled()) ? "01" : "00";
        String value = "00-" + context.traceId() + "-" + context.spanId() + "-" + flags;
        return valid(value) ? Optional.of(value) : Optional.empty();
    }
}
