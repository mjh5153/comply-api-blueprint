package io.github.mjh5153.comply.runtime.api.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** RFC 9457 (formerly 7807) problem responses; never echo request content. */
public final class Problems {
    private Problems() {
    }

    public static Map<String, Object> body(int status, String type, String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "urn:comply:problem:" + type);
        body.put("title", title);
        body.put("status", status);
        return body;
    }

    public static void write(HttpServletResponse response, ObjectMapper mapper, int status, String type, String title)
            throws IOException {
        write(response, mapper, status, type, title, null);
    }

    /** As {@link #write(HttpServletResponse, ObjectMapper, int, String, String)} with an additive {@code code} member. */
    public static void write(HttpServletResponse response, ObjectMapper mapper, int status, String type, String title,
            String code) throws IOException {
        Map<String, Object> body = body(status, type, title);
        if (code != null) {
            body.put("code", code);
        }
        response.setStatus(status);
        response.setContentType("application/problem+json");
        mapper.writeValue(response.getOutputStream(), body);
    }
}
