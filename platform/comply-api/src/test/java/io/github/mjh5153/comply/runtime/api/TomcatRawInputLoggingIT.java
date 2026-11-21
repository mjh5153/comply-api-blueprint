package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Tomcat logs the raw request target and the rejected header line of a malformed request at INFO, but only for the
 * first occurrence per protocol processor (UserDataHelper, 24 hours), and recycled processors keep that state. A test
 * inside a shared, already-used context could therefore pass vacuously. Each case here starts its own application, so
 * its connector and processors are new and the first malformed request is exactly the one Tomcat would log.
 */
@ExtendWith(OutputCaptureExtension.class)
class TomcatRawInputLoggingIT {

    /** Boots a fresh application, sends one raw request, returns the status line and shuts it down. */
    private static String sendToFreshApplication(String rawRequest) throws Exception {
        Map<String, Object> properties = new LinkedHashMap<>(ApiTestDatabase.properties());
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(ComplyApiApplication.class)
                .profiles("local")
                .properties("server.port=0")
                .properties(properties)
                .run()) {
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            try (Socket socket = new Socket("localhost", port)) {
                OutputStream out = socket.getOutputStream();
                out.write(rawRequest.getBytes(StandardCharsets.UTF_8));
                out.flush();
                return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                        .lines().findFirst().orElse("");
            }
        }
    }

    @Test
    @Tag("OBS-03")
    void OBS03_aMalformedRequestTargetOrHeaderLineNeverEchoesRawInputIntoTheLogs(CapturedOutput output)
            throws Exception {
        String queryMarker = "LEAKQ-marker-4f1e";
        String tokenMarker = "LEAKH-bearer-marker-77c0";

        // (a) an invalid character in the request target.
        String statusA = sendToFreshApplication(
                "GET /v1/me?q={" + queryMarker + "} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
        // (b) a control character in a header line that carries a bearer token.
        String statusB = sendToFreshApplication("GET /v1/me HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "
                + tokenMarker + "\u0001x\r\nConnection: close\r\n\r\n");

        // Both really were rejected by the container's parser, so the logging path was exercised.
        assertThat(statusA).startsWith("HTTP/1.1 400");
        assertThat(statusB).startsWith("HTTP/1.1 400");
        assertThat(output.getAll()).doesNotContain(queryMarker, tokenMarker, "LEAKQ", "LEAKH", "Bearer");
    }
}
