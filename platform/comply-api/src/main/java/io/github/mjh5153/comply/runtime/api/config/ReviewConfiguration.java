package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcReviewRepository;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewService;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.runtime.api.observability.MicrometerReviewTelemetry;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@Implements({"FR-07", "SCAN-23"})
public class ReviewConfiguration {
    @Bean
    OperatorAccess operatorAccess(@Value("${comply.operator-tenant-id:}") String operatorTenantId) {
        return new OperatorAccess(operatorTenantId);
    }

    @Bean
    ReviewTelemetry reviewTelemetry(ObservationRegistry registry, TenantRefHasher hasher) {
        return new MicrometerReviewTelemetry(registry, hasher);
    }

    @Bean
    ReviewService reviewService(JdbcReviewRepository repository, ReviewTelemetry telemetry) {
        return new ReviewService(repository, repository, telemetry, Clock.systemUTC());
    }

    @Bean
    PublicationService publicationService(PublicationRepository repository, ReviewTelemetry telemetry) {
        return new PublicationService(repository, telemetry, Clock.systemUTC());
    }
}
