package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-11"})
class TempFileStagedContentTest {

    @TempDir
    Path dir;

    @Test
    @Tag("ING-11")
    void ING11_bytesStreamToAPrivateTempFileWhileTheirHashIsComputedAndCloseDeletesIt() throws Exception {
        byte[] body = "<part>164</part>".getBytes(StandardCharsets.UTF_8);
        TempFileStagedContent staged = TempFileStagedContent.stage(dir, new ByteArrayInputStream(body),
                "application/xml", null);
        assertThat(staged.sha256()).isEqualTo(ContentHash.of(body));
        assertThat(staged.bytes()).isEqualTo(body.length);
        assertThat(staged.compressedBytes()).isEqualTo(body.length);
        assertThat(staged.contentType()).isEqualTo("application/xml");
        try (InputStream in = staged.open()) {
            assertThat(in.readAllBytes()).isEqualTo(body);
        }
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(staged.path()))).isEqualTo("rw-------");
        staged.close();
        assertThat(staged.path()).doesNotExist();
    }

    @Test
    @Tag("ING-11")
    void ING11_aFailedStreamLeavesNoTempFile() {
        InputStream failing = new InputStream() {
            private int left = 100;

            @Override
            public int read() throws IOException {
                if (left-- <= 0) {
                    throw new IOException("connection reset");
                }
                return 'x';
            }
        };
        assertThatThrownBy(() -> TempFileStagedContent.stage(dir, failing, "application/xml", null))
                .isInstanceOf(IOException.class);
        try (Stream<Path> left = Files.list(dir)) {
            assertThat(left).isEmpty();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
