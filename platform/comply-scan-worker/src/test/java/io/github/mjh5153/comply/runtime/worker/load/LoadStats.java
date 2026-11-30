package io.github.mjh5153.comply.runtime.worker.load;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Nearest-rank percentiles over a latency sample in milliseconds. */
@Implements({"TEST-10"})
final class LoadStats {
    private LoadStats() {
    }

    static long percentile(List<Long> sample, double p) {
        if (sample.isEmpty()) {
            throw new IllegalArgumentException("empty sample");
        }
        List<Long> sorted = new ArrayList<>(sample);
        Collections.sort(sorted);
        int rank = (int) Math.ceil(p * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }
}
