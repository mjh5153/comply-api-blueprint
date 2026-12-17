package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PerfOriginIT {

    @Test
    @Tag("PERF-07")
    void PERF07_theOriginServesSyntheticHostsOverVerifiedTlsAndRecordsEveryRequest() throws Exception {
        Scenario smoke = Scenario.load("smoke");
        List<SyntheticSource> sources = RegistryGenerator.sources(smoke, "o");
        PerfCertificates certs = PerfCertificates.create();
        try (PerfOrigin origin = PerfOrigin.start(certs)) {
            origin.stub(OriginPlan.of(smoke, sources).stubs(OriginPlan.Epoch.PRIME));
            FetcherNetwork network = PerfNetwork.forOrigin(origin.httpsPort(), certs.root());
            OkHttpClient client = new OkHttpClient.Builder().dns(network.dns())
                    .socketFactory(network.socketFactory())
                    .sslSocketFactory(network.sslSocketFactory(), network.trustManager()).build();
            SyntheticSource oscal = sources.stream().filter(s -> s.kind() == SourceKind.OSCAL).findFirst().orElseThrow();

            try (Response response = client.newCall(new Request.Builder()
                    .url("https://" + oscal.host() + OriginPlan.OSCAL_PATH).build()).execute()) {
                assertThat(response.code()).isEqualTo(200);
            }
            assertThat(origin.journal()).singleElement().satisfies(r -> {
                assertThat(r.host()).isEqualTo(oscal.host());
                assertThat(r.status()).isEqualTo(200);
            });
        }
    }
}
