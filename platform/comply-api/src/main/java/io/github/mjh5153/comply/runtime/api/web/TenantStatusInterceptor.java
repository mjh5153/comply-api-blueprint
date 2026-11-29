package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.ActiveTenantCheck;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Refuses every tenant request once the tenant's deletion was requested (DATA-15). Registered for {@code /v1/**} but
 * not {@code /v1/admin/**}; the error maps to 403 TENANT_NOT_ACTIVE through {@link LifecycleProblems}.
 */
@Implements({"DATA-15"})
public final class TenantStatusInterceptor implements HandlerInterceptor {
    private final ActiveTenantCheck check;

    public TenantStatusInterceptor(ActiveTenantCheck check) {
        this.check = check;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        check.requireActive();
        return true;
    }
}
