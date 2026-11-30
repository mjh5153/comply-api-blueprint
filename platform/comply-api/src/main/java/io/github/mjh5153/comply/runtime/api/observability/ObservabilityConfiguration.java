package io.github.mjh5153.comply.runtime.api.observability;

import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.DisposerPool;
import io.github.mjh5153.comply.adapters.jdbc.PoolUsage;
import io.github.mjh5153.comply.adapters.jdbc.PublisherPool;
import io.github.mjh5153.comply.adapters.jdbc.RelayPool;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.config.RuntimeConfiguration;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.servlet.HandlerMapping;

@Configuration(proxyBeanMethods = false)
@Implements({"FR-12", "OBS-01", "OBS-22"})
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

    /** One db_pool_usage event per configured pool every 60 s; the pools are never exposed (OBS-22). */
    @Bean
    PoolUsageReporter poolUsageReporter(DataSource dataSource, PublisherPool publisher, RelayPool relay,
            DisposerPool disposer) {
        return new PoolUsageReporter(List.of(
                () -> PoolUsage.of("main", unwrapped(dataSource)),
                () -> publisher.usage("publisher"),
                () -> relay.usage("relay"),
                () -> disposer.usage("disposer")));
    }

    private static DataSource unwrapped(DataSource dataSource) {
        if (dataSource instanceof HikariDataSource) {
            return dataSource;
        }
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (SQLException | RuntimeException e) {
            return dataSource;
        }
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
