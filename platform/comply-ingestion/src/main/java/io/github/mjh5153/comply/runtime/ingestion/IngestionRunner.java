package io.github.mjh5153.comply.runtime.ingestion;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Phase 1: proves the job reaches its backing service and completes. Phase 2 replaces the body with the pipeline.
 * The liveness query reads no tenant data, so it needs no tenant context and opens no transaction.
 */
@Component
@Implements({"TF-06"})
public class IngestionRunner implements CommandLineRunner {
    private static final Logger LOG = LoggerFactory.getLogger(IngestionRunner.class);
    private final JdbcClient jdbc;

    public IngestionRunner(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(String... args) {
        jdbc.sql("select 1").query(Integer.class).single();
        LOG.info("ingestion run completed", kv("event", "ingestion_run_completed"));
    }
}
