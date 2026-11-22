package io.github.mjh5153.comply.adapters.fetch;

import java.security.KeyStore;
import java.util.Objects;
import javax.net.SocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.Dns;

/** DNS, sockets and trust for the fetcher. Production uses the system resolver and the JDK trust store. */
public record FetcherNetwork(Dns dns, SocketFactory socketFactory, SSLSocketFactory sslSocketFactory,
        X509TrustManager trustManager) {

    public FetcherNetwork {
        Objects.requireNonNull(dns, "dns");
        Objects.requireNonNull(socketFactory, "socketFactory");
        Objects.requireNonNull(sslSocketFactory, "sslSocketFactory");
        Objects.requireNonNull(trustManager, "trustManager");
    }

    public static FetcherNetwork system() {
        try {
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init((KeyStore) null);
            X509TrustManager trust = null;
            for (TrustManager manager : factory.getTrustManagers()) {
                if (manager instanceof X509TrustManager x509) {
                    trust = x509;
                }
            }
            if (trust == null) {
                throw new IllegalStateException("no X509 trust manager");
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[] {trust}, null);
            return new FetcherNetwork(Dns.SYSTEM, SocketFactory.getDefault(), context.getSocketFactory(), trust);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("cannot initialize TLS", e);
        }
    }
}
