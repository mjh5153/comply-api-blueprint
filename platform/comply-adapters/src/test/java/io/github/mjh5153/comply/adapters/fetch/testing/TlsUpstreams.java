package io.github.mjh5153.comply.adapters.fetch.testing;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Slf4jNotifier;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.net.SocketFactory;
import okhttp3.Dns;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;

/**
 * Upstreams for tests, so no test ever contacts a live authority (PRE-06, TEST-16). WireMock serves HTTPS on
 * 127.0.0.1 with a certificate from a test CA for the two registry host names. The fetcher under test gets a stub
 * DNS (registry names resolve to {@link #TEST_ADDRESS}, a documentation address) and a socket factory that records
 * the address the fetcher asked for and connects to WireMock instead. TLS still verifies the certificate chain and
 * the host name against the test CA.
 */
@Implements({"TEST-16", "PRE-06"})
public final class TlsUpstreams implements AutoCloseable {
    public static final String TEST_ADDRESS = "203.0.113.10";
    private static final char[] PASSWORD = "test-only-keystore".toCharArray();

    private final HeldCertificate root;
    private final WireMockServer server;
    private final Path keystore;
    private final List<String> lookups = Collections.synchronizedList(new ArrayList<>());
    private final List<InetSocketAddress> connections = Collections.synchronizedList(new ArrayList<>());

    private TlsUpstreams(HeldCertificate root, WireMockServer server, Path keystore) {
        this.root = root;
        this.server = server;
        this.keystore = keystore;
    }

    public static TlsUpstreams start() {
        try {
            HeldCertificate root = new HeldCertificate.Builder().certificateAuthority(0)
                    .commonName("comply test root").build();
            HeldCertificate leaf = new HeldCertificate.Builder().commonName("comply test upstream")
                    .addSubjectAlternativeName("raw.githubusercontent.com")
                    .addSubjectAlternativeName("www.ecfr.gov")
                    .signedBy(root).build();
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            store.setKeyEntry("upstream", leaf.keyPair().getPrivate(), PASSWORD,
                    new Certificate[] {leaf.certificate(), root.certificate()});
            Path keystore = Files.createTempFile("comply-upstream-", ".p12");
            try (OutputStream out = Files.newOutputStream(keystore)) {
                store.store(out, PASSWORD);
            }
            WireMockServer server = new WireMockServer(WireMockConfiguration.options()
                    .httpDisabled(true)
                    .dynamicHttpsPort()
                    .bindAddress("127.0.0.1")
                    .gzipDisabled(true)
                    .notifier(new Slf4jNotifier(false))
                    .keystoreType("PKCS12")
                    .keystorePath(keystore.toString())
                    .keystorePassword(new String(PASSWORD))
                    .keyManagerPassword(new String(PASSWORD)));
            server.start();
            return new TlsUpstreams(root, server, keystore);
        } catch (Exception e) {
            throw new IllegalStateException("cannot start TLS upstreams", e);
        }
    }

    public WireMockServer wireMock() {
        return server;
    }

    /** Every name resolves to the documentation address; connections go to WireMock; the test CA is trusted. */
    public FetcherNetwork network() {
        return networkResolvingTo(TEST_ADDRESS);
    }

    /** DNS answers with exactly these addresses (literals), for blocked-address tests. */
    public FetcherNetwork networkResolvingTo(String... addresses) {
        HandshakeCertificates trusted = new HandshakeCertificates.Builder()
                .addTrustedCertificate(root.certificate()).build();
        return new FetcherNetwork(stubDns(addresses), new RoutingSocketFactory(),
                trusted.sslSocketFactory(), trusted.trustManager());
    }

    /** Trusts a different CA, so the WireMock certificate fails verification. */
    public FetcherNetwork untrustedNetwork() {
        HeldCertificate otherRoot = new HeldCertificate.Builder().certificateAuthority(0)
                .commonName("some other root").build();
        HandshakeCertificates trusted = new HandshakeCertificates.Builder()
                .addTrustedCertificate(otherRoot.certificate()).build();
        return new FetcherNetwork(stubDns(TEST_ADDRESS), new RoutingSocketFactory(),
                trusted.sslSocketFactory(), trusted.trustManager());
    }

    /** Host names the fetcher asked DNS for, in order. */
    public List<String> lookups() {
        return List.copyOf(lookups);
    }

    /** Addresses the fetcher tried to connect to (before routing to WireMock), in order. */
    public List<InetSocketAddress> connections() {
        return List.copyOf(connections);
    }

    /** Forgets recorded lookups, connections and WireMock requests and stubs. */
    public void reset() {
        lookups.clear();
        connections.clear();
        server.resetAll();
    }

    @Override
    public void close() {
        server.stop();
        try {
            Files.deleteIfExists(keystore);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Dns stubDns(String... addresses) {
        return hostname -> {
            lookups.add(hostname);
            List<InetAddress> answer = new ArrayList<>();
            for (String literal : addresses) {
                try {
                    answer.add(InetAddress.getByAddress(hostname, InetAddress.getByName(literal).getAddress()));
                } catch (UnknownHostException e) {
                    throw new IllegalArgumentException("not an address literal: " + literal, e);
                }
            }
            return answer;
        };
    }

    private final class RoutingSocketFactory extends SocketFactory {
        @Override
        public Socket createSocket() {
            return new Socket() {
                @Override
                public void connect(SocketAddress endpoint, int timeout) throws IOException {
                    connections.add((InetSocketAddress) endpoint);
                    super.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.httpsPort()), timeout);
                }
            };
        }

        @Override
        public Socket createSocket(String host, int port) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }

        @Override
        public Socket createSocket(InetAddress host, int port) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }
    }
}
