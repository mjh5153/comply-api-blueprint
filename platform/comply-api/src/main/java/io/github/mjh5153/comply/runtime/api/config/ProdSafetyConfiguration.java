package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.util.ClassUtils;

/** Refuses to start in prod if the test authenticator could be wired (SEC-01). Runs before any bean is created. */
@Configuration(proxyBeanMethods = false)
@Profile("prod")
@Implements({"SEC-01"})
public class ProdSafetyConfiguration {
    static final String TEST_AUTHENTICATOR = "io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator";

    @Bean
    static BeanFactoryPostProcessor refuseTestAuthenticator() {
        return beanFactory -> {
            if (ClassUtils.isPresent(TEST_AUTHENTICATOR, beanFactory.getBeanClassLoader())) {
                throw new IllegalStateException(
                        "prod profile refuses to start: TestTenantAuthenticator is on the classpath");
            }
        };
    }
}
