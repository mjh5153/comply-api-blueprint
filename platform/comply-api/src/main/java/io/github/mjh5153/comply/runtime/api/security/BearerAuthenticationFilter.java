package io.github.mjh5153.comply.runtime.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.web.Problems;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Binds TenantContext from the validated identity for the duration of the request (SEC-01, SEC-04, INV-07). On the
 * three scheduler routes a verified scheduler token is tried before the tenant authenticator (TB6).
 */
@Implements({"SEC-01", "SEC-04", "INV-07", "SCAN-23"})
public final class BearerAuthenticationFilter extends OncePerRequestFilter {
    public static final String TENANT_ATTRIBUTE = "comply.tenant_id";
    private final TenantAuthenticator authenticator;
    private final SchedulerCallerAuthenticator scheduler;
    private final ObjectMapper mapper;

    public BearerAuthenticationFilter(TenantAuthenticator authenticator, SchedulerCallerAuthenticator scheduler,
            ObjectMapper mapper) {
        this.authenticator = authenticator;
        this.scheduler = scheduler;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        String token = header != null && header.startsWith("Bearer ") ? header.substring(7).strip() : null;
        Optional<AuthenticatedPrincipal> principal = Optional.empty();
        if (token != null && SchedulerCallerAuthenticator.appliesTo(request.getMethod(), request.getRequestURI())) {
            // TB6: on the scheduler's own routes a verified scheduler token is tried first; otherwise the tenant
            // sign-in authenticator decides, as on every other route.
            principal = scheduler.authenticate(token);
        }
        if (principal.isEmpty() && token != null) {
            principal = authenticator.authenticate(token);
        }
        if (principal.isEmpty()) {
            response.setHeader("WWW-Authenticate", "Bearer");
            Problems.write(response, mapper, 401, "unauthenticated", "A valid bearer token is required");
            return;
        }
        request.setAttribute(TENANT_ATTRIBUTE, principal.get().tenantId());
        try {
            TenantContext.runAs(principal.get(), () -> {
                try {
                    chain.doFilter(request, response);
                } catch (IOException | ServletException e) {
                    throw new CheckedTunnel(e);
                }
            });
        } catch (CheckedTunnel tunnel) {
            // Rethrow the original checked exception so outer filters and error mapping see the real type.
            if (tunnel.getCause() instanceof IOException io) {
                throw io;
            }
            throw (ServletException) tunnel.getCause();
        }
    }

    private static final class CheckedTunnel extends RuntimeException {
        CheckedTunnel(Exception cause) {
            super(cause);
        }
    }
}
