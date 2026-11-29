package io.github.mjh5153.comply.runtime.worker;

import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.push;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestPushAuthenticator.class, ReaderHooks.class, ScanWorkerFailureIT.Flaky.class})
class ScanWorkerFailureIT {
    static Published published;

    /**
     * Wraps the worker DataSource. While armed for a scan, the first connection requested after that scan has entered
     * EVALUATING fails once with a transient connection error, as a database restart would.
     */
    static final class FlakyDataSource extends DelegatingDataSource {
        static volatile UUID armedFor;

        FlakyDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            failOnce();
            return super.getConnection();
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            failOnce();
            return super.getConnection(username, password);
        }

        private static void failOnce() throws SQLException {
            UUID scan = armedFor;
            if (scan == null) {
                return;
            }
            String status = WorkerTestSupport.DB.admin().sql("select status from comply.scan where scan_id = :s")
                    .param("s", scan).query(String.class).optional().orElse("");
            if (status.equals("EVALUATING")) {
                armedFor = null;
                throw new SQLTransientConnectionException("connection reset");
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Flaky {
        @Bean
        static BeanPostProcessor flakyDataSourcePostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    return bean instanceof DataSource dataSource && !(bean instanceof FlakyDataSource)
                            ? new FlakyDataSource(dataSource) : bean;
                }
            };
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @BeforeAll
    static void publish() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
        published = WorkerTestSupport.publishRuleset();
    }

    @AfterEach
    void leaveNothingActive() {
        FlakyDataSource.armedFor = null;
        ReaderHooks.reset();
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @Tag("TEST-08")
    void TEST08_databaseInterruptionIsTransientAndResumes() {
        Seeded seeded = WorkerTestSupport.queuedScan(published);
        FlakyDataSource.armedFor = seeded.scanId();

        assertThat(push(http, seeded.message())).as("the interrupted delivery is retried").isEqualTo(503);

        assertThat(FlakyDataSource.armedFor).as("the fault fired").isNull();
        Map<String, Object> row = WorkerTestSupport.scanRow(seeded.scanId());
        assertThat(row.get("status")).isEqualTo("FAILED_RETRYABLE");
        assertThat(row.get("resume_status")).isEqualTo("EVALUATING");
        assertThat(row.get("failure_code")).isEqualTo("DB_UNAVAILABLE");
        assertThat(WorkerTestSupport.count("scan_result", seeded.scanId())).isZero();

        assertThat(push(http, seeded.message())).as("the redelivery resumes").isEqualTo(204);

        assertThat(WorkerTestSupport.scanRow(seeded.scanId()).get("status")).isEqualTo("COMPLETED");
        assertThat(WorkerTestSupport.count("scan_result", seeded.scanId())).isEqualTo(1);
        assertThat(WorkerTestSupport.count("applicability_result", seeded.scanId())).isEqualTo(2);
    }

    @Test
    @Tag("TEST-08")
    void TEST08_aMissingPinnedVersionIsPermanent() {
        Seeded seeded = WorkerTestSupport.queuedScan(published);
        ReaderHooks.catalogMissing = true;

        assertThat(push(http, seeded.message())).isEqualTo(204);

        Map<String, Object> row = WorkerTestSupport.scanRow(seeded.scanId());
        assertThat(row.get("status")).isEqualTo("FAILED_PERMANENT");
        assertThat(row.get("failure_code")).isEqualTo("PINNED_VERSION_MISSING");
        assertThat(WorkerTestSupport.count("scan_result", seeded.scanId())).isZero();

        long version = (Long) row.get("version");
        ReaderHooks.catalogMissing = false;
        assertThat(push(http, seeded.message())).as("a redelivery of a permanent failure").isEqualTo(204);
        Map<String, Object> after = WorkerTestSupport.scanRow(seeded.scanId());
        assertThat(after.get("status")).isEqualTo("FAILED_PERMANENT");
        assertThat(after.get("version")).isEqualTo(version);
    }
}
