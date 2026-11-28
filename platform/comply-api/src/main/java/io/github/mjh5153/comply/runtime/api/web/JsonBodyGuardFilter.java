package io.github.mjh5153.comply.runtime.api.web;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.mjh5153.comply.Implements;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bounds request bodies and rejects any tenant identifier supplied in JSON (SEC-01, INV-07, ARCH-21). */
@Implements({"SEC-01", "INV-07", "ARCH-21", "NFR-08"})
public final class JsonBodyGuardFilter extends OncePerRequestFilter {
    private final ObjectMapper mapper;
    /**
     * Rejects trailing tokens so "{}{\"tenantId\":...}" cannot smuggle a second document past the guard, and duplicate
     * keys so the guard and the later binder can never see different values for the same key.
     */
    private final ObjectReader reader;
    private final int maxBodyBytes;

    public JsonBodyGuardFilter(ObjectMapper mapper, int maxBodyBytes) {
        this.mapper = mapper;
        this.reader = mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBodyBytes) {
            Problems.write(response, mapper, 413, "body-too-large", "Request body exceeds the limit");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(maxBodyBytes + 1);
        if (body.length > maxBodyBytes) {
            Problems.write(response, mapper, 413, "body-too-large", "Request body exceeds the limit");
            return;
        }
        if (body.length > 0) {
            JsonNode json;
            try {
                json = reader.readTree(body);
            } catch (IOException e) {
                // In-memory bytes: any IOException (including CharConversionException for bad UTF-32) is a parse failure.
                Problems.write(response, mapper, 400, "malformed-json", "Request body is not valid JSON");
                return;
            }
            if (containsTenantKey(json)) {
                Problems.write(response, mapper, 400, "tenant-in-body",
                        "Tenant is derived from the authenticated identity and must not be sent",
                        "TENANT_ID_NOT_ALLOWED");
                return;
            }
        }
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    static boolean containsTenantKey(JsonNode node) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String key = field.getKey().replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
                if (key.equals("tenantid") || key.equals("tenant") || containsTenantKey(field.getValue())) {
                    return true;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (containsTenantKey(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("async body reading is not supported");
                }

                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] target, int off, int len) {
                    return in.read(target, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String name = getCharacterEncoding();
            Charset charset = StandardCharsets.UTF_8;
            if (name != null) {
                try {
                    charset = Charset.forName(name);
                } catch (IllegalArgumentException e) {
                    charset = StandardCharsets.UTF_8;
                }
            }
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
