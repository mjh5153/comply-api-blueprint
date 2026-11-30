package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.config.MeterFilterReply;
import java.util.Set;

/** Denies any comply.* meter tagged with a key outside the approved low-cardinality set (OBS-29, decision 21). */
@Implements({"OBS-29"})
public final class ComplyMeterTagGuard implements MeterFilter {

    static final Set<String> APPROVED_TAG_KEYS = Set.of("source_id", "outcome", "status", "reason", "kind", "error",
            "stage", "direction", "policy", "copy", "pool");

    @Override
    public MeterFilterReply accept(Meter.Id id) {
        if (!id.getName().startsWith("comply.")) {
            return MeterFilterReply.NEUTRAL;
        }
        for (Tag tag : id.getTagsAsIterable()) {
            if (!APPROVED_TAG_KEYS.contains(tag.getKey())) {
                return MeterFilterReply.DENY;
            }
        }
        return MeterFilterReply.NEUTRAL;
    }
}
