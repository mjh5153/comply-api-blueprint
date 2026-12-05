package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ReviewReadService;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

/** Query parameters and response headers shared by the workbench reads (RGW-API-01, -03, -07; D10). */
@Implements({"RGW-API-01", "RGW-API-03", "RGW-API-07"})
final class ReadParams {
    private static final Pattern LIMIT = Pattern.compile("[1-9][0-9]{0,2}");

    private ReadParams() {
    }

    /** Absent means the default; anything but a plain 1..100 is INVALID_REQUEST, never clamped. */
    static int limit(String value) {
        if (value == null) {
            return ReviewReadService.DEFAULT_LIMIT;
        }
        if (!LIMIT.matcher(value).matches() || Integer.parseInt(value) > ReviewReadService.MAX_LIMIT) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        return Integer.parseInt(value);
    }

    /** Absent means no filter; an empty or unknown name is INVALID_REQUEST. */
    static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        throw new AdminCatalogDraftController.InvalidRequest();
    }

    static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    static ResponseEntity<Map<String, Object>> noStore(ResponseEntity<Map<String, Object>> problem) {
        return ResponseEntity.status(problem.getStatusCode()).headers(problem.getHeaders())
                .cacheControl(CacheControl.noStore()).body(problem.getBody());
    }
}
