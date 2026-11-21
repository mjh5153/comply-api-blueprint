package io.github.mjh5153.comply.runtime.api.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.config.RuntimeConfiguration;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.servlet.HandlerMapping;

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

    /**
     * Server spans must not carry the raw request path: the default convention records it as the high-cardinality
     * "http.url" key. It is replaced by the route template (or "unmatched").
     */
    @Bean
    ObservationFilter routeTemplateOnlyObservationFilter() {
        return (Observation.Context context) -> {
            if (context instanceof ServerRequestObservationContext) {
                Object pattern = ((ServerRequestObservationContext) context).getCarrier()
                        .getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                context.removeHighCardinalityKeyValue("http.url");
                context.addHighCardinalityKeyValue(
                        KeyValue.of("http.url", pattern == null ? "unmatched" : pattern.toString()));
            }
            return context;
        };
    }
}
