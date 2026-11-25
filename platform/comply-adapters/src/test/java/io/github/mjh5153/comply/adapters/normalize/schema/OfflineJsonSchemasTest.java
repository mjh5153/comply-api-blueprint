package io.github.mjh5153.comply.adapters.normalize.schema;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

@Implements({"FR-05"})
class OfflineJsonSchemasTest {
    @Test
    @Tag("FR-05")
    @Tag("NORM-04")
    void FR05_NORM04_dateTimeFollowsRfc3339IncludingAnUnknownLocalOffset() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var schema = OfflineJsonSchemas.draft07().getSchema("{\"type\":\"string\",\"format\":\"date-time\"}");

        for (String ok : new String[] {"2026-10-22T11:30:00.00000-00:00", "2024-01-01T00:00:00Z",
                "2023-10-12T00:00:00.000000-04:00", "2024-02-29T23:59:60+05:30"}) {
            assertThat(schema.validate(mapper.readTree("\"" + ok + "\""))).as(ok).isEmpty();
        }
        for (String bad : new String[] {"2024-01-01T00:00:00", "2024-13-01T00:00:00Z", "2023-02-29T00:00:00Z",
                "2024-01-01T24:00:00Z", "2024-01-01T00:00:00+24:00", "not-a-date"}) {
            assertThat(schema.validate(mapper.readTree("\"" + bad + "\""))).as(bad).isNotEmpty();
        }
    }

    @Test
    @Tag("FR-05")
    void FR05_aRemoteRefIsNeverFetched() throws Exception {
        // The library logs the refusal at ERROR; silence only that logger, only for this test.
        Logger library = (Logger) LoggerFactory.getLogger("com.networknt.schema.JsonSchemaFactory");
        Level before = library.getLevel();
        library.setLevel(Level.OFF);
        WireMockServer server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
        server.start();
        try {
            server.stubFor(get(anyUrl()).willReturn(aResponse().withBody("{\"type\":\"string\"}")));
            String schema = "{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                    + "\"$ref\":\"http://127.0.0.1:" + server.port() + "/remote.json\"}";

            assertThatThrownBy(() -> OfflineJsonSchemas.draft07().getSchema(schema)
                    .validate(new ObjectMapper().readTree("\"x\"")))
                    .isInstanceOf(RuntimeException.class);
            assertThat(server.findAll(anyRequestedFor(anyUrl()))).isEmpty();
        } finally {
            library.setLevel(before);
            server.stop();
        }
    }
}
