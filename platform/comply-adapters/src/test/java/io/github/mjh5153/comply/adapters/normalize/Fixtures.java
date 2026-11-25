package io.github.mjh5153.comply.adapters.normalize;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/** Reads the pinned normalization fixtures from the test classpath (TEST-02). */
@Implements({"TEST-02"})
public final class Fixtures {
    private static final ObjectMapper JSON = new ObjectMapper();

    private Fixtures() {
    }

    public static byte[] bytes(String relative) {
        try (InputStream in = Fixtures.class.getClassLoader().getResourceAsStream("fixtures/normalize/" + relative)) {
            if (in == null) {
                throw new IllegalArgumentException("no fixture " + relative);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode json(String relative) {
        try {
            return JSON.readTree(bytes(relative));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
