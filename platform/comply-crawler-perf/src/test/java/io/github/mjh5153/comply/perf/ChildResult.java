package io.github.mjh5153.comply.perf;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/** What the crawler child measured; rssPeakMiB is null off Linux. */
public record ChildResult(int exitCode, double runSeconds, double fetchP50Ms, double fetchP95Ms, double fetchP99Ms,
        double normalizeP95Ms, double sleptSeconds, double heapPeakMiB, Double rssPeakMiB, double gcPauseMs,
        double bytesFetchedMiB, double retries, double rateLimited) {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public ChildResult withExitCode(int code) {
        return new ChildResult(code, runSeconds, fetchP50Ms, fetchP95Ms, fetchP99Ms, normalizeP95Ms, sleptSeconds,
                heapPeakMiB, rssPeakMiB, gcPauseMs, bytesFetchedMiB, retries, rateLimited);
    }

    public void write(Path file) {
        try {
            MAPPER.writeValue(file.toFile(), this);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static ChildResult read(Path file) {
        try {
            return MAPPER.readValue(file.toFile(), ChildResult.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
