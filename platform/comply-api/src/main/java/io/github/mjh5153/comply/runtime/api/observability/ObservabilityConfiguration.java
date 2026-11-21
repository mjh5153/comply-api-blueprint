package io.github.mjh5153.comply.runtime.api.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.config.RuntimeConfiguration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@Implements({"FR-12", "OBS-01"})
public class ObservabilityConfiguration {

    /**
     * The HMAC key comes only from configuration (COMPLY_TENANT_REF_KEY); a missing, empty or short key fails the
     * context in every profile. The key is never logged.
     */
    @Bean
    TenantRefHasher tenantRefHasher(@Value("${comply.tenant-ref-key}") String key) {
        return TenantRefHasher.fromConfiguredKey(key);
    }

    @Bean
    FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilter(TenantRefHasher hasher) {
        FilterRegistrationBean<RequestLoggingFilter> registration =
                new FilterRegistrationBean<>(new RequestLoggingFilter(hasher));
        registration.setOrder(RuntimeConfiguration.REQUEST_LOGGING_ORDER);
        return registration;
    }
}
