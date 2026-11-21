package io.github.mjh5153.comply.runtime.api.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.security.BearerAuthenticationFilter;
import io.github.mjh5153.comply.shared.domain.TenantId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * One structured line per request: method, route template (never the raw path or query), status, duration and, when
 * authenticated, tenant_ref. Bodies, headers, tokens and the subject are never read.
 */
@Implements({"OBS-01", "OBS-03", "FR-12", "DATA-21"})
public final class RequestLoggingFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(RequestLoggingFilter.class);
    private final TenantRefHasher hasher;

    public RequestLoggingFilter(TenantRefHasher hasher) {
        this.hasher = hasher;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Skip only a genuine actuator request: both the raw URI (what Spring MVC routes on) and the container-normalised
        // path must be under /actuator. "/actuator/../v1/me" and "/v1/me/../../actuator/health" are each logged.
        String normalised = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
        return isActuator(request.getRequestURI()) && isActuator(normalised);
    }

    private static boolean isActuator(String path) {
        return path != null && (path.equals("/actuator") || path.startsWith("/actuator/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        // Unhandled exceptions: the 500 is set later by the container, so response.getStatus() would still say 200.
        // Only the exception's simple class name is logged, never its message or stack trace; it is rethrown.
        int failedStatus = 0;
        String errorType = null;
        try {
            chain.doFilter(request, response);
        } catch (RuntimeException | IOException | ServletException | Error e) {
            // After commit the client already saw response.getStatus(); only an uncommitted response becomes a 500.
            failedStatus = response.isCommitted() ? response.getStatus() : 500;
            // Spring wraps handler exceptions in a ServletException; report the wrapped type.
            Throwable reported = e instanceof ServletException && e.getCause() != null ? e.getCause() : e;
            errorType = reported.getClass().getSimpleName();
            throw e;
        } finally {
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            List<Object> fields = new ArrayList<>(List.of(
                    kv("event", "http_request_completed"),
                    kv("http_method", request.getMethod()),
                    kv("http_route", pattern == null ? "unmatched" : pattern.toString()),
                    kv("http_status", failedStatus != 0 ? failedStatus : response.getStatus()),
                    kv("duration_ms", (System.nanoTime() - start) / 1_000_000)));
            if (errorType != null) {
                fields.add(kv("error_type", errorType));
            }
            // Read after the chain returns: the authentication filter sets the attribute inside it.
            // A request rejected by the body guard has no tenant_ref by design: the guard runs before authentication.
            Object tenant = request.getAttribute(BearerAuthenticationFilter.TENANT_ATTRIBUTE);
            if (tenant instanceof TenantId) {
                fields.add(kv("tenant_ref", hasher.refFor((TenantId) tenant)));
            }
            LOG.info("http request completed", fields.toArray());
        }
    }
}
