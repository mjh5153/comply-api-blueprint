package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Boot applies every MeterFilter bean to every MeterRegistry before any meter is registered. */
@AutoConfiguration
@Implements({"OBS-29"})
public class ComplyObservabilityAutoConfiguration {

    @Bean
    ComplyMeterTagGuard complyMeterTagGuard() {
        return new ComplyMeterTagGuard();
    }
}
