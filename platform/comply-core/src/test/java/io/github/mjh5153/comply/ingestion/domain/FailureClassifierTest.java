package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"REL-03"})
class FailureClassifierTest {

    @Test
    @Tag("REL-03")
    void REL03_onlyRateLimitAndGatewayStatusesAreTransient() {
        for (int status : List.of(429, 502, 503, 504)) {
            assertThat(FailureClassifier.forStatus(status)).as("" + status).isEqualTo(FailureClass.TRANSIENT);
        }
        for (int status : List.of(400, 401, 403, 404, 410, 418, 500, 501, 505)) {
            assertThat(FailureClassifier.forStatus(status)).as("" + status).isEqualTo(FailureClass.UPSTREAM_ERROR);
        }
        for (int status : List.of(200, 304, 301, 302, 303, 307, 308, 99, 600)) {
            assertThatThrownBy(() -> FailureClassifier.forStatus(status)).as("" + status)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
