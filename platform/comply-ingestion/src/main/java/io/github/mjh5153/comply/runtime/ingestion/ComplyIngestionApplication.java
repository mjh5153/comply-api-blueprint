package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import java.util.ArrayList;
import java.util.List;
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
     * Runs the job and returns the process exit status: 0 when every due check has a recorded outcome, 1 when an
     * outcome could not be recorded or startup fails. Spring has already logged a startup failure by the time it is
     * rethrown here.
     */
    static int execute(String... args) {
        return execute(List.of(), args);
    }

    /** As {@link #execute(String...)}, with extra configuration sources; job tests pass IngestionTestBeans. */
    static int execute(List<Class<?>> extraSources, String... args) {
        List<Class<?>> sources = new ArrayList<>();
        sources.add(ComplyIngestionApplication.class);
        sources.addAll(extraSources);
        try {
            return SpringApplication.exit(SpringApplication.run(sources.toArray(new Class<?>[0]), args));
        } catch (RuntimeException failure) {
            return 1;
        }
    }
}
