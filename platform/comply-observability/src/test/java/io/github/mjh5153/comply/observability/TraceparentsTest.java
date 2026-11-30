package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.mjh5153.comply.Implements;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"GCP-12"})
class TraceparentsTest {
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    @Tag("GCP-12")
    void GCP12_aTraceparentIsW3cVersionZeroAndItsTraceIdIsTheSecondField() {
        assertThat(Traceparents.valid("00-" + TRACE + "-00f067aa0ba902b7-01")).isTrue();
        assertThat(Traceparents.valid("00-" + TRACE.toUpperCase() + "-00f067aa0ba902b7-01")).isFalse();
        assertThat(Traceparents.valid("01-" + TRACE + "-00f067aa0ba902b7-01")).isFalse();
        assertThat(Traceparents.valid("00-" + TRACE + "-00f067aa0ba902b7")).isFalse();
        assertThat(Traceparents.valid(null)).isFalse();
        assertThat(Traceparents.traceId("00-" + TRACE + "-00f067aa0ba902b7-01")).isEqualTo(TRACE);
        assertThatThrownBy(() -> Traceparents.traceId("nonsense")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("GCP-12")
    void GCP12_theCurrentTraceparentComesFromTheCurrentSpanAndIsEmptyWithoutOne() {
        Tracer tracer = mock(Tracer.class);
        assertThat(Traceparents.current(tracer)).isEmpty();

        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn(TRACE);
        when(context.spanId()).thenReturn("00f067aa0ba902b7");
        when(context.sampled()).thenReturn(Boolean.TRUE);
        assertThat(Traceparents.current(tracer)).contains("00-" + TRACE + "-00f067aa0ba902b7-01");
        when(context.sampled()).thenReturn(null);
        assertThat(Traceparents.current(tracer)).contains("00-" + TRACE + "-00f067aa0ba902b7-00");
    }
}
