package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Properties;

/** What the parent tells the crawler child. The file holds a test database password, so it is owner-only. */
public record ChildConfig(String dbUrl, String dbUser, String dbPassword, int originPort, Path rootPem,
        Path registryDir, String gcsEndpoint, String bucket, Duration clockOffset, Path resultFile) {

    public void write(Path file) {
        Properties p = new Properties();
        p.setProperty("dbUrl", dbUrl);
        p.setProperty("dbUser", dbUser);
        p.setProperty("dbPassword", dbPassword);
        p.setProperty("originPort", Integer.toString(originPort));
        p.setProperty("rootPem", rootPem.toString());
        p.setProperty("registryDir", registryDir.toString());
        p.setProperty("gcsEndpoint", gcsEndpoint);
        p.setProperty("bucket", bucket);
        p.setProperty("clockOffset", clockOffset.toString());
        p.setProperty("resultFile", resultFile.toString());
        try {
            Files.deleteIfExists(file);
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Files.createFile(file, java.nio.file.attribute.PosixFilePermissions
                        .asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(file);
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                p.store(out, "perf child config");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static ChildConfig read(Path file) {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ChildConfig(p.getProperty("dbUrl"), p.getProperty("dbUser"), p.getProperty("dbPassword"),
                Integer.parseInt(p.getProperty("originPort")), Path.of(p.getProperty("rootPem")),
                Path.of(p.getProperty("registryDir")), p.getProperty("gcsEndpoint"), p.getProperty("bucket"),
                Duration.parse(p.getProperty("clockOffset")), Path.of(p.getProperty("resultFile")));
    }
}
