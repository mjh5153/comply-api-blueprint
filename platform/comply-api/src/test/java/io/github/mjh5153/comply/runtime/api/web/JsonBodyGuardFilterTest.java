package io.github.mjh5153.comply.runtime.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class JsonBodyGuardFilterTest {
    private static final int LIMIT = 16;
    private final ObjectMapper mapper = new ObjectMapper();

    /** An endless body that counts every byte handed out and fails loudly if anyone reads far past the limit. */
    private static final class EndlessCountingStream extends ServletInputStream {
        private final long failAfter;
        long bytesRead;

        EndlessCountingStream(long failAfter) {
            this.failAfter = failAfter;
        }

        private void take(long n) {
            bytesRead += n;
            if (bytesRead > failAfter) {
                throw new IllegalStateException("read " + bytesRead + " bytes: the memory bound is not enforced");
            }
        }

        @Override
        public int read() {
            take(1);
            return 'x';
        }

        @Override
        public int read(byte[] target, int off, int len) {
            take(len);
            Arrays.fill(target, off, off + len, (byte) 'x');
            return len;
        }

        @Override
        public boolean isFinished() {
            return false;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
        }
    }

    @Test
    @Tag("ARCH-21")
    @Tag("NFR-08")
    void ARCH21_NFR08_anEndlessBodyWithoutContentLengthIsRejected413AfterReadingAtMostLimitPlusOneBytes()
            throws ServletException, IOException {
        EndlessCountingStream endless = new EndlessCountingStream(LIMIT + 64L);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/me") {
            @Override
            public ServletInputStream getInputStream() {
                return endless;
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> reached = new AtomicReference<>();

        new JsonBodyGuardFilter(mapper, LIMIT).doFilter(request, response,
                (req, res) -> reached.set((HttpServletRequest) req));

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(reached.get()).isNull();
        assertThat(endless.bytesRead).isEqualTo(LIMIT + 1L);
    }

    @Test
    @Tag("ARCH-21")
    @Tag("NFR-08")
    void ARCH21_NFR08_aDeclaredContentLengthOverTheLimitIsRejected413WithoutReadingTheBody()
            throws ServletException, IOException {
        EndlessCountingStream endless = new EndlessCountingStream(0);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/me") {
            @Override
            public ServletInputStream getInputStream() {
                return endless;
            }

            @Override
            public long getContentLengthLong() {
                return LIMIT + 1L;
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();

        new JsonBodyGuardFilter(mapper, LIMIT).doFilter(request, response, (req, res) -> { });

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(endless.bytesRead).isZero();
    }

    private HttpServletRequest pass(MockHttpServletRequest request) throws ServletException, IOException {
        AtomicReference<HttpServletRequest> reached = new AtomicReference<>();
        FilterChain chain = (req, res) -> reached.set((HttpServletRequest) req);
        new JsonBodyGuardFilter(mapper, 1024).doFilter(request, new MockHttpServletResponse(), chain);
        return reached.get();
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_theBodyHandedDownstreamIsTheSameBytesThroughBulkReadAndStreamRead()
            throws ServletException, IOException {
        String json = "{\"note\":\"abcdef\"}";
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/me");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));

        HttpServletRequest downstream = pass(request);

        byte[] bulk = new byte[64];
        int n = downstream.getInputStream().read(bulk, 0, bulk.length);
        assertThat(new String(bulk, 0, n, StandardCharsets.UTF_8)).isEqualTo(json);
        MockHttpServletRequest again = new MockHttpServletRequest("POST", "/v1/me");
        again.setContent(json.getBytes(StandardCharsets.UTF_8));
        assertThat(new String(pass(again).getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(json);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_theReaderHandedDownstreamHonoursTheDeclaredCharsetAndFallsBackToUtf8()
            throws ServletException, IOException {
        String json = "{\"note\":\"café\"}";
        MockHttpServletRequest utf16 = new MockHttpServletRequest("POST", "/v1/me");
        // Jackson auto-detects UTF-16BE, so the guard accepts it; only a charset-honouring reader decodes it back.
        utf16.setCharacterEncoding("UTF-16BE");
        utf16.setContent(json.getBytes(StandardCharsets.UTF_16BE));
        MockHttpServletRequest unset = new MockHttpServletRequest("POST", "/v1/me");
        unset.setContent(json.getBytes(StandardCharsets.UTF_8));
        MockHttpServletRequest bogus = new MockHttpServletRequest("POST", "/v1/me") {
            @Override
            public String getCharacterEncoding() {
                return "not-a-charset";
            }
        };
        bogus.setContent(json.getBytes(StandardCharsets.UTF_8));

        try (BufferedReader a = pass(utf16).getReader();
                BufferedReader b = pass(unset).getReader();
                BufferedReader c = pass(bogus).getReader()) {
            assertThat(a.readLine()).isEqualTo(json);
            assertThat(b.readLine()).isEqualTo(json);
            assertThat(c.readLine()).isEqualTo(json);
        }
    }
}
