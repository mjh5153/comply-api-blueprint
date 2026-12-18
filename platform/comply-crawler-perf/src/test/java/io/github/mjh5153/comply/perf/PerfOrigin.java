package io.github.mjh5153.comply.perf;

import com.github.tomakehurst.wiremock.client.HttpAdminClient;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.security.NoClientAuthenticator;
import java.util.List;
import wiremock.org.apache.hc.client5.http.config.RequestConfig;
import wiremock.org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import wiremock.org.apache.hc.client5.http.impl.classic.HttpClients;
import wiremock.org.apache.hc.core5.util.Timeout;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** The fake origin in its own container, so its CPU is not counted against the crawler. */
public final class PerfOrigin implements AutoCloseable {
    public record OriginRequest(String host, String path, long startedAtMillis, long totalMillis, int status) {
    }

    private final GenericContainer<?> container;
    private final WireMock admin;
    private final CloseableHttpClient adminClient;

    private PerfOrigin(GenericContainer<?> container) {
        this.container = container;
        // The big-artifact stubs carry 45 and 60 MiB bodies through the admin API, so one call can outlast the
        // client's default read timeout.
        this.adminClient = HttpClients.custom().setDefaultRequestConfig(
                RequestConfig.custom().setResponseTimeout(Timeout.ofMinutes(10)).build()).build();
        this.admin = new WireMock(new HttpAdminClient("http", container.getHost(), container.getMappedPort(8080), "",
                null, NoClientAuthenticator.noClientAuthenticator(), adminClient));
    }

    public static PerfOrigin start(PerfCertificates certs) {
        GenericContainer<?> c = new GenericContainer<>(DockerImageName.parse("wiremock/wiremock:3.13.2"))
                .withExposedPorts(8080, 8443)
                .withCopyFileToContainer(MountableFile.forHostPath(certs.keystore()), "/home/wiremock/origin.p12")
                .withCommand("--port", "8080", "--https-port", "8443",
                        "--https-keystore", "/home/wiremock/origin.p12", "--keystore-type", "PKCS12",
                        "--keystore-password", certs.keystorePassword(),
                        "--key-manager-password", certs.keystorePassword(),
                        "--disable-gzip", "--max-request-journal-entries", "200000")
                .waitingFor(Wait.forHttp("/__admin/health").forPort(8080));
        c.start();
        return new PerfOrigin(c);
    }

    public int httpsPort() {
        return container.getMappedPort(8443);
    }

    public void stub(List<MappingBuilder> stubs) {
        admin.resetMappings();
        admin.resetRequests();
        stubs.forEach(admin::register);
    }

    public List<OriginRequest> journal() {
        return admin.getServeEvents().stream().map(PerfOrigin::toRequest).toList();
    }

    private static OriginRequest toRequest(ServeEvent event) {
        LoggedRequest r = event.getRequest();
        // HTTP/2 carries the host as :authority, so there is no Host header; getHost() covers both.
        String host = r.getHost();
        long total = event.getTiming() == null || event.getTiming().getTotalTime() == null
                ? 0 : event.getTiming().getTotalTime();
        int status = event.getResponse() == null ? 0 : event.getResponse().getStatus();
        return new OriginRequest(host, r.getUrl(), r.getLoggedDate().getTime(), total, status);
    }

    @Override
    public void close() {
        try {
            adminClient.close();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            container.stop();
        }
    }
}
