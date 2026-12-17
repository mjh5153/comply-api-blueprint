package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.security.cert.X509Certificate;
import java.util.List;
import javax.net.SocketFactory;
import okhttp3.Dns;
import okhttp3.tls.HandshakeCertificates;

/** The fetcher's network for perf runs: stub DNS, routing to the local origin, the perf CA as the only trust. */
public final class PerfNetwork {
    private PerfNetwork() {
    }

    public static FetcherNetwork forOrigin(int httpsPort, X509Certificate root) {
        HandshakeCertificates trusted = new HandshakeCertificates.Builder().addTrustedCertificate(root).build();
        Dns dns = hostname -> {
            try {
                return List.of(InetAddress.getByAddress(hostname,
                        InetAddress.getByName(TlsUpstreams.TEST_ADDRESS).getAddress()));
            } catch (java.net.UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        };
        SocketFactory routing = new SocketFactory() {
            @Override
            public Socket createSocket() {
                return new Socket() {
                    @Override
                    public void connect(SocketAddress endpoint, int timeout) throws IOException {
                        super.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), httpsPort), timeout);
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
        };
        return new FetcherNetwork(dns, routing, trusted.sslSocketFactory(), trusted.trustManager());
    }
}
