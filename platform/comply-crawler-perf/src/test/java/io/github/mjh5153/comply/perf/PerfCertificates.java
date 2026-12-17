package io.github.mjh5153.comply.perf;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.UUID;
import okhttp3.tls.HeldCertificate;

public final class PerfCertificates {
    private final HeldCertificate root;
    private final Path keystore;
    private final String password;

    private PerfCertificates(HeldCertificate root, Path keystore, String password) {
        this.root = root;
        this.keystore = keystore;
        this.password = password;
    }

    public static PerfCertificates create() {
        try {
            HeldCertificate root = new HeldCertificate.Builder().certificateAuthority(0)
                    .commonName("comply perf root").build();
            HeldCertificate leaf = new HeldCertificate.Builder().commonName("comply perf origin")
                    .addSubjectAlternativeName("*.perf.invalid").signedBy(root).build();
            String password = UUID.randomUUID().toString();
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            store.setKeyEntry("origin", leaf.keyPair().getPrivate(), password.toCharArray(),
                    new Certificate[] {leaf.certificate(), root.certificate()});
            Path keystore = Files.createTempFile("comply-perf-origin-", ".p12");
            try (OutputStream out = Files.newOutputStream(keystore)) {
                store.store(out, password.toCharArray());
            }
            return new PerfCertificates(root, keystore, password);
        } catch (Exception e) {
            throw new IllegalStateException("cannot create perf certificates", e);
        }
    }

    public Path keystore() {
        return keystore;
    }

    public String keystorePassword() {
        return password;
    }

    public X509Certificate root() {
        return root.certificate();
    }

    public Path writeRootPem(Path dir) throws java.io.IOException {
        Path pem = dir.resolve("perf-root.pem");
        Files.writeString(pem, root.certificatePem(), StandardCharsets.US_ASCII);
        return pem;
    }
}
