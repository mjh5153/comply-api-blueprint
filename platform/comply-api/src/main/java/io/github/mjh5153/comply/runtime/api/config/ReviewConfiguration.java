package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcCarryDecisionRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcCatalogDiffReadRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcReviewReadRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcReviewRepository;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.review.application.CarryForwardService;
import io.github.mjh5153.comply.review.application.CatalogDiffService;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewReadService;
import io.github.mjh5153.comply.review.application.ReviewService;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.runtime.api.observability.MicrometerReviewTelemetry;
import io.github.mjh5153.comply.runtime.api.observability.ReviewGauges;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Implements({"FR-07", "SCAN-23", "RGW-API-01", "RGW-API-03", "RKG-08", "RKG-22"})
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
        return new ReviewService(repository, repository, telemetry, SystemClock.utc());
    }

    @Bean
    ReviewReadService reviewReadService(JdbcReviewReadRepository repository) {
        return new ReviewReadService(repository);
    }

    @Bean
    PublicationService publicationService(PublicationRepository repository, ReviewTelemetry telemetry) {
        return new PublicationService(repository, telemetry, SystemClock.utc());
    }

    @Bean
    CarryForwardService carryForwardService(JdbcReviewRepository drafts, JdbcCarryDecisionRepository decisions) {
        return new CarryForwardService(drafts, decisions, SystemClock.utc());
    }

    @Bean
    CatalogDiffService catalogDiffService(JdbcReviewRepository drafts, JdbcCatalogDiffReadRepository diffs,
                                      PublicationRepository publication) {
        return new CatalogDiffService(drafts, diffs, publication, SystemClock.utc());
    }

    @Bean
    ReviewGauges reviewGauges(JdbcReviewRepository source, MeterRegistry registry) {
        return new ReviewGauges(source, registry, SystemClock.utc());
    }
}
