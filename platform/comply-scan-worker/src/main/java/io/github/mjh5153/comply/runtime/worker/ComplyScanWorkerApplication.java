package io.github.mjh5153.comply.runtime.worker;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Push-subscription worker (Phase 4 adds the endpoint). Phase 1: health, metrics, bounded pool (TF-07, TF-08). */
@SpringBootApplication
@Import(JdbcAdapters.class)
@Implements({"TF-07", "TF-08", "ARCH-03"})
public class ComplyScanWorkerApplication {
    public static void main(String[] args) {
        SpringApplication.run(ComplyScanWorkerApplication.class, args);
    }
}
