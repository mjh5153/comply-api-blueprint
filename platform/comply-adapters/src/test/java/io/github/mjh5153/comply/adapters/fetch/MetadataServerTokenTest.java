package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import java.time.Duration;
import java.time.Instant;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The metadata token source against a loopback stub: caching until 60 s before expiry, and no token in text. */
@Implements({"SCAN-14"})
class MetadataServerTokenTest {
    private static final String PATH = "/token";
    private WireMockServer server;

    @BeforeEach
    void start() {
        server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    @Tag("SCAN-14")
    void SCAN14_theMetadataTokenIsCachedUntilSixtySecondsBeforeItExpires() {
        server.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(200)
                .withBody("{\"access_token\":\"tok-1-secret\",\"expires_in\":300,\"token_type\":\"Bearer\"}")));
        MutableClock clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
        MetadataServerToken source = new MetadataServerToken(new OkHttpClient(),
                "http://127.0.0.1:" + server.port() + PATH, clock);

        assertThat(source.get()).isEqualTo("tok-1-secret");
        clock.advance(Duration.ofSeconds(239));
        assertThat(source.get()).isEqualTo("tok-1-secret");
        server.verify(1, getRequestedFor(urlPathEqualTo(PATH)).withHeader("Metadata-Flavor", equalTo("Google")));

        clock.advance(Duration.ofSeconds(1));
        assertThat(source.get()).isEqualTo("tok-1-secret");
        server.verify(2, getRequestedFor(urlPathEqualTo(PATH)));
        assertThat(source.toString()).doesNotContain("tok-1-secret");

        server.resetAll();
        server.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(500).withBody("tok-1-secret")));
        clock.advance(Duration.ofSeconds(600));
        Throwable failure = catchThrowable(source::get);
        assertThat(failure).isInstanceOf(TransientFailure.class);
        assertThat(failure.getMessage()).doesNotContain("tok-1-secret");
    }
}
