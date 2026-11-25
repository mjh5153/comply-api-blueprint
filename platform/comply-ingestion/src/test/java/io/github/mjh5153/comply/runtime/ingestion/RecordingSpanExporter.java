package io.github.mjh5153.comply.runtime.ingestion;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Keeps every exported span in memory. Boot's batch processor calls {@link #shutdown()} only after its final flush,
 * so a recorded shutdown proves the spans were flushed when the job closed (OBS-29). Unlike the SDK's in-memory
 * exporter it keeps the spans after shutdown, so a test can read them once the job has exited.
 */
final class RecordingSpanExporter implements SpanExporter {
    private final List<SpanData> spans = new CopyOnWriteArrayList<>();
    private volatile boolean shutDown;

    @Override
    public CompletableResultCode export(Collection<SpanData> batch) {
        spans.addAll(batch);
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode flush() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
        shutDown = true;
        return CompletableResultCode.ofSuccess();
    }

    List<SpanData> spans() {
        return List.copyOf(spans);
    }

    boolean isShutDown() {
        return shutDown;
    }
}
