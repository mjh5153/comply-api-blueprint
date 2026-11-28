package io.github.mjh5153.comply.runtime.api;

import io.github.mjh5153.comply.adapters.jdbc.AgentAdapters;
import io.github.mjh5153.comply.adapters.jdbc.JdbcAdapters;
import io.github.mjh5153.comply.adapters.jdbc.ReviewAdapters;
import io.github.mjh5153.comply.adapters.jdbc.ScanAdapters;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({JdbcAdapters.class, ReviewAdapters.class, AgentAdapters.class, ScanAdapters.class})
public class ComplyApiApplication {
    public static void main(String[] args) {
        SpringApplication.run(ComplyApiApplication.class, args);
    }
}
