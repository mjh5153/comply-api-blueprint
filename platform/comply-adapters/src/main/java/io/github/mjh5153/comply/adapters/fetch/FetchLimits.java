package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Objects;

/** Hard limits on one fetch, including every retry and redirect (SEC-15, ING-10). */
@Implements({"SEC-15", "ING-10"})
public record FetchLimits(Duration connect, Duration read, Duration total, long maxCompressedBytes,
        long maxDecompressedBytes, int maxRedirects) {

    public FetchLimits {
        Objects.requireNonNull(connect, "connect");
        Objects.requireNonNull(read, "read");
        Objects.requireNonNull(total, "total");
        if (maxCompressedBytes < 1 || maxDecompressedBytes < maxCompressedBytes) {
            throw new IllegalArgumentException("byte limits must be positive and decompressed >= compressed");
        }
        if (maxRedirects < 0 || maxRedirects > 3) {
            throw new IllegalArgumentException("at most 3 redirects are allowed");
        }
    }

    public static FetchLimits production() {
        return new FetchLimits(Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofMinutes(5),
                50L * 1024 * 1024, 200L * 1024 * 1024, 3);
    }
}
