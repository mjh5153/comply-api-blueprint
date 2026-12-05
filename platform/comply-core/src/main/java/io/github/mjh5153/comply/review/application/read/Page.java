package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/** One page of items; next is the key of the last item when more rows exist, else null. */
@Implements({"RGW-API-01", "RGW-API-03"})
public record Page<T, K>(List<T> items, K next) {
    public Page {
        items = List.copyOf(items);
    }
}
