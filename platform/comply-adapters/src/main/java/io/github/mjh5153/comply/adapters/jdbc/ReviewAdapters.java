package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Review and publication adapters; imported by comply-api only (decision 10). */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02", "AGT-29", "DATA-17", "RGW-API-06", "RKG-08", "RKG-22"})
public class ReviewAdapters {
    @Bean
    JdbcReviewReadRepository jdbcReviewReadRepository(DataSource dataSource) {
        return new JdbcReviewReadRepository(dataSource);
    }

    @Bean
    JdbcCatalogDiffReadRepository jdbcCatalogDiffReadRepository(DataSource dataSource) {
        return new JdbcCatalogDiffReadRepository(dataSource);
    }

    @Bean
    JdbcReviewRepository jdbcReviewRepository(DataSource dataSource) {
        return new JdbcReviewRepository(dataSource, new NetworkntCanonicalValidator());
    }

    @Bean
    JdbcProposalDecisionRepository jdbcProposalDecisionRepository(DataSource dataSource) {
        return new JdbcProposalDecisionRepository(dataSource);
    }

    @Bean
    JdbcCarryDecisionRepository jdbcCarryDecisionRepository(DataSource dataSource) {
        return new JdbcCarryDecisionRepository(dataSource);
    }

    @Bean(destroyMethod = "close")
    PublisherPool publisherPool(@Value("${comply.publisher-db.url:}") String url,
                                @Value("${comply.publisher-db.user:}") String user,
                                @Value("${comply.publisher-db.password:}") String password,
                                @Value("${comply.publisher-pool-size:2}") int poolSize) {
        return PublisherPool.configured(url, user, password, poolSize);
    }

    @Bean
    PublicationRepository publicationRepository(PublisherPool pool) {
        return new JdbcPublicationRepository(pool);
    }
}
