package io.github.mjh5153.comply.runtime.worker;

import io.github.mjh5153.comply.runtime.worker.security.PushAuthenticator;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Test only: accepts the single bearer {@value #HEADER}, in place of the deny-all default. Import it per test class. */
@TestConfiguration(proxyBeanMethods = false)
class TestPushAuthenticator {
    static final String HEADER = "Bearer test-push";

    @Bean
    @Primary
    PushAuthenticator testPushAuthenticator() {
        return header -> HEADER.equals(header);
    }
}
