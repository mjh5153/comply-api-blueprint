package io.github.mjh5153.comply.runtime.worker.load;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.worker.security.PushAuthenticator;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * The load harness's push authenticator: accepts the single bearer {@value #HEADER}. The worker's own
 * TestPushAuthenticator is package-private, so the harness has its own. A TestConfiguration, so the worker ITs'
 * component scan never picks it up next to TestPushAuthenticator.
 */
@TestConfiguration(proxyBeanMethods = false)
@Implements({"DEC-LOAD-HARNESS"})
public class LoadPushAuthenticator {
    static final String HEADER = "Bearer load-push";

    @Bean
    @Primary
    PushAuthenticator loadPushGate() {
        return header -> HEADER.equals(header);
    }
}
