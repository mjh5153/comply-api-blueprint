package io.github.mjh5153.comply.runtime.api.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.security.BearerAuthenticationFilter;
import io.github.mjh5153.comply.runtime.api.security.DenyAllTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.web.JsonBodyGuardFilter;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
@Implements({"SEC-01", "INV-07", "ARCH-21", "NFR-08"})
public class RuntimeConfiguration {
    public static final int REQUEST_LOGGING_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;
    public static final int BODY_GUARD_ORDER = Ordered.HIGHEST_PRECEDENCE + 20;
    public static final int AUTHENTICATION_ORDER = Ordered.HIGHEST_PRECEDENCE + 30;

    /** Fail-closed default until the Identity Platform adapter lands (DEC-IDP, Phase 4). */
    @Bean
    @Profile("!test")
    TenantAuthenticator denyAllTenantAuthenticator() {
        return new DenyAllTenantAuthenticator();
    }

    @Bean
    FilterRegistrationBean<JsonBodyGuardFilter> jsonBodyGuardFilter(
            ObjectMapper objectMapper, @Value("${comply.http.max-body-bytes}") int maxBodyBytes) {
        FilterRegistrationBean<JsonBodyGuardFilter> registration =
                new FilterRegistrationBean<>(new JsonBodyGuardFilter(objectMapper, maxBodyBytes));
        registration.addUrlPatterns("/v1/*");
        registration.setOrder(BODY_GUARD_ORDER);
        return registration;
    }

    @Bean
    FilterRegistrationBean<BearerAuthenticationFilter> bearerAuthenticationFilter(
            TenantAuthenticator authenticator, ObjectMapper objectMapper) {
        FilterRegistrationBean<BearerAuthenticationFilter> registration =
                new FilterRegistrationBean<>(new BearerAuthenticationFilter(authenticator, objectMapper));
        registration.addUrlPatterns("/v1/*", "/internal/outbox/*", "/internal/disposition/*",
                "/internal/derived-state/*");
        registration.setOrder(AUTHENTICATION_ORDER);
        return registration;
    }
}
