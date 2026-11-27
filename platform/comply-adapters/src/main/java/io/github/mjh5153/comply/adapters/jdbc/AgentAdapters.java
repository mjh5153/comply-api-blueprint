package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Agent persistence adapters on the API pool; imported by comply-api only (Task 7). */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02", "AGT-29"})
public class AgentAdapters {
    @Bean
    JdbcEvidenceReader jdbcEvidenceReader(DataSource dataSource) {
        return new JdbcEvidenceReader(dataSource);
    }

    @Bean
    JdbcAgentRecordRepository jdbcAgentRecordRepository(DataSource dataSource) {
        return new JdbcAgentRecordRepository(dataSource);
    }

    @Bean
    JdbcProposalRepository jdbcProposalRepository(DataSource dataSource) {
        return new JdbcProposalRepository(dataSource);
    }

    @Bean
    JdbcFactCatalog jdbcFactCatalog(DataSource dataSource) {
        return new JdbcFactCatalog(dataSource);
    }
}
