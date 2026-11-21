package io.github.mjh5153.comply.runtime.api.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class LoggingConfigurationTest {

    static String resource(String name) throws Exception {
        try (InputStream in = LoggingConfigurationTest.class.getClassLoader().getResourceAsStream(name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @Tag("TF-11")
    void TF11_loggingWritesOnlyToAConsoleAppenderAndNeverToLocalFiles() throws Exception {
        String fragment = resource("comply/logback-json.xml");
        String runtime = resource("logback-spring.xml");
        String application = resource("application.yaml");

        assertThat(fragment).contains("ch.qos.logback.core.ConsoleAppender", "net.logstash.logback.encoder.LogstashEncoder")
                .doesNotContain("FileAppender", "<file>", "System.err");
        assertThat(runtime).contains("<include resource=\"comply/logback-json.xml\"/>").doesNotContain("<appender");
        assertThat(application).doesNotContainPattern("(?m)^\\s*file:").doesNotContain("logging.file");
    }
}
