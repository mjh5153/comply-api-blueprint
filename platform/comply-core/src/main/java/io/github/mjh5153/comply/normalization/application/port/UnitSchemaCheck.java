package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;

/** Whether one stored unit still validates against its canonical schema. Review uses it without depending on normalization (decision 9). */
@Implements({"NORM-16", "FR-05"})
public interface UnitSchemaCheck {
    boolean valid(ParserId parser, NormalizedUnit unit);
}
