package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Cloud Run job: run once, exit with a status code, keep no local state (TF-06). */
@SpringBootApplication
@Import(JdbcAdapters.class)
@Implements({"TF-06", "ARCH-03"})
public class ComplyIngestionApplication {
    public static void main(String[] args) {
        System.exit(execute(args));
    }

    /**
     * Runs the job and returns the process exit status: 0 on completion, 1 when startup or the run fails (for example
     * the database is unreachable). Spring has already logged the failure by the time it is rethrown here.
     */
    static int execute(String... args) {
        try {
            return SpringApplication.exit(SpringApplication.run(ComplyIngestionApplication.class, args));
        } catch (RuntimeException failure) {
            return 1;
        }
    }
}
