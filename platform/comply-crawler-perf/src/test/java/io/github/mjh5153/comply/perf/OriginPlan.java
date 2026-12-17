package io.github.mjh5153.comply.perf;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * What the fake origin answers, per synthetic source and epoch. PRIME is the untimed run that stores validators;
 * TIMED is the measured run. Bodies are the normalizer fixtures from the adapters test-jar, made unique per source
 * and epoch with trailing whitespace that every parser skips.
 */
public final class OriginPlan {
    public enum Epoch { PRIME, TIMED }

    static final String OSCAL_PATH =
            "/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json";
    static final String VERSIONS_PATH = "/api/versioner/v1/versions/title-45.json";
    static final List<String> PARTS = List.of("160", "162", "164");
    static final String PRIME_DATE = "2026-10-01";
    static final String CHANGED_DATE = "2026-11-19";

    private final Scenario scenario;
    private final List<SyntheticSource> sources;
    private final Map<String, Fault> faultByHost = new HashMap<>();
    private final Map<String, Fault> faultBySource = new HashMap<>();

    private OriginPlan(Scenario scenario, List<SyntheticSource> sources) {
        this.scenario = scenario;
        this.sources = List.copyOf(sources);
        List<String> hosts = new ArrayList<>(new TreeSet<>(sources.stream().map(SyntheticSource::host).toList()));
        int next = 0;
        Scenario.Faults f = scenario.faults();
        next = assign(hosts, next, f.slowShare(), Fault.SLOW);
        next = assign(hosts, next, f.rateLimitedShare(), Fault.RATE_LIMITED);
        next = assign(hosts, next, f.serverErrorShare(), Fault.SERVER_ERROR);
        next = assign(hosts, next, f.hangShare(), Fault.HANG);
        for (int i = 0; i < f.offAllowRedirects() && next < hosts.size(); i++) {
            faultByHost.put(hosts.get(next++), Fault.OFF_ALLOW_REDIRECT);
        }
        List<SyntheticSource> oscal = sources.stream().filter(s -> s.kind() == SourceKind.OSCAL).toList();
        if (scenario.bigArtifactMiB() != null && !oscal.isEmpty()) {
            faultBySource.put(oscal.get(0).sourceId(), Fault.BIG);
        }
        if (scenario.oversizeArtifactMiB() != null && oscal.size() > 1) {
            faultBySource.put(oscal.get(1).sourceId(), Fault.OVERSIZE);
        }
    }

    private int assign(List<String> hosts, int from, double share, Fault fault) {
        int count = (int) Math.ceil(share * hosts.size());
        int i = from;
        for (; i < Math.min(hosts.size(), from + count); i++) {
            faultByHost.put(hosts.get(i), fault);
        }
        return i;
    }

    public static OriginPlan of(Scenario scenario, List<SyntheticSource> sources) {
        return new OriginPlan(scenario, sources);
    }

    public Fault fault(SyntheticSource s) {
        return faultBySource.getOrDefault(s.sourceId(), faultByHost.getOrDefault(s.host(), Fault.NONE));
    }

    public boolean changed(SyntheticSource s) {
        return scenario.cold() || s.index() < Math.ceil(scenario.changedShare() * scenario.sources());
    }

    public Map<String, Long> minIntervalMillisByHost(int maxRequestsPerMinute) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (SyntheticSource s : sources) {
            out.put(s.host(), 60_000L / maxRequestsPerMinute);
        }
        return out;
    }

    public List<MappingBuilder> stubs(Epoch epoch) {
        List<MappingBuilder> out = new ArrayList<>();
        for (SyntheticSource s : sources) {
            // Faults apply only to the timed run; priming must store a clean baseline.
            Fault fault = epoch == Epoch.TIMED ? fault(s) : Fault.NONE;
            boolean fresh = epoch == Epoch.PRIME || changed(s);
            String tag = s.sourceId() + "-" + (fresh ? epoch.name() : Epoch.PRIME.name());
            if (s.kind() == SourceKind.OSCAL) {
                out.add(oscal(s, fault, tag, epoch == Epoch.TIMED && !fresh));
            } else {
                String date = epoch == Epoch.TIMED && fresh && !scenario.cold() ? CHANGED_DATE : PRIME_DATE;
                for (String part : PARTS) {
                    out.add(get(urlPathEqualTo(VERSIONS_PATH)).withHost(equalTo(s.host()))
                            .withQueryParam("part", equalTo(part))
                            .willReturn(faulted(fault, s, aResponse().withStatus(200)
                                    .withHeader("Content-Type", "application/json")
                                    .withBody("{\"content_versions\": [], \"meta\": {\"title\": \"45\","
                                            + " \"latest_amendment_date\": \"" + date + "\"}}"))));
                    out.add(get(urlPathEqualTo("/api/versioner/v1/full/" + date + "/title-45.xml"))
                            .withHost(equalTo(s.host())).withQueryParam("part", equalTo(part))
                            .willReturn(faulted(fault, s, aResponse().withStatus(200)
                                    .withHeader("Content-Type", "application/xml")
                                    .withBody(unique(fixture("fixtures/normalize/ecfr/part-" + part + ".xml"),
                                            tag + part)))));
                }
            }
        }
        return out;
    }

    private MappingBuilder oscal(SyntheticSource s, Fault fault, String tag, boolean unchanged) {
        String etag = "\"" + tag + "\"";
        if (unchanged) {
            return get(urlPathEqualTo(OSCAL_PATH)).withHost(equalTo(s.host()))
                    .willReturn(faulted(fault, s, aResponse().withStatus(304).withHeader("ETag", etag)));
        }
        byte[] body = unique(fixture("fixtures/normalize/nist/catalog-excerpt.json"), tag);
        if (fault == Fault.BIG) {
            body = padTo(body, scenario.bigArtifactMiB());
        } else if (fault == Fault.OVERSIZE) {
            body = padTo(body, scenario.oversizeArtifactMiB());
        }
        return get(urlPathEqualTo(OSCAL_PATH)).withHost(equalTo(s.host()))
                .willReturn(faulted(fault, s, aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json").withHeader("ETag", etag).withBody(body)));
    }

    private ResponseDefinitionBuilder faulted(Fault fault, SyntheticSource s, ResponseDefinitionBuilder ok) {
        return switch (fault) {
            case SLOW -> ok.withFixedDelay(8_000);
            case RATE_LIMITED -> aResponse().withStatus(429).withHeader("Retry-After", "2");
            case SERVER_ERROR -> aResponse().withStatus(503);
            case HANG -> ok.withFixedDelay(70_000);
            case OFF_ALLOW_REDIRECT -> aResponse().withStatus(302)
                    .withHeader("Location", "https://outside.perf.invalid/elsewhere");
            case NONE, BIG, OVERSIZE -> ok;
        };
    }

    static byte[] fixture(String path) {
        try (InputStream in = OriginPlan.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + path + " (adapters test-jar)");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Appends whitespace encoding the tag's hash: every parser skips it, and each body hashes differently. */
    static byte[] unique(byte[] body, String tag) {
        StringBuilder ws = new StringBuilder("\n");
        for (char c : Integer.toBinaryString(tag.hashCode()).toCharArray()) {
            ws.append(c == '1' ? '\t' : ' ');
        }
        byte[] tail = ws.append('\n').toString().getBytes(StandardCharsets.US_ASCII);
        byte[] out = Arrays.copyOf(body, body.length + tail.length);
        System.arraycopy(tail, 0, out, body.length, tail.length);
        return out;
    }

    static byte[] padTo(byte[] body, int mebibytes) {
        int size = mebibytes * 1024 * 1024;
        byte[] out = Arrays.copyOf(body, Math.max(size, body.length));
        Arrays.fill(out, body.length, out.length, (byte) ' ');
        return out;
    }
}
