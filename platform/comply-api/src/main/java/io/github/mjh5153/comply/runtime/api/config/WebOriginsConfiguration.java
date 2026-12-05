package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * Exact-origin CORS for /v1 (RGW-API-08, D7). Always registered: with no configured origin every cross-origin request
 * is refused with Spring's plain 403. Runs before the body guard and authentication, so a preflight never needs a token.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"RGW-API-08"})
public class WebOriginsConfiguration {
    public static final int CORS_ORDER = Ordered.HIGHEST_PRECEDENCE + 15;
    private static final Pattern ORIGIN = Pattern.compile(
            "^https://[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*(:[0-9]{1,5})?$"
                    + "|^http://localhost(:[0-9]{1,5})?$");

    @Bean
    FilterRegistrationBean<CorsFilter> corsFilter(@Value("${comply.web.origins:}") String origins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(parse(origins));
        config.setAllowedMethods(List.of("GET", "POST"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setAllowCredentials(false);
        config.setMaxAge(600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/v1/**", config);
        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.addUrlPatterns("/v1/*");
        registration.setOrder(CORS_ORDER);
        return registration;
    }

    /** Comma-separated exact origins; a bad entry stops startup and is named by position only, never by value. */
    static List<String> parse(String origins) {
        if (origins == null || origins.isBlank()) {
            return List.of();
        }
        List<String> parsed = new ArrayList<>();
        String[] entries = origins.split(",", -1);
        for (int i = 0; i < entries.length; i++) {
            String origin = entries[i].strip();
            if (!ORIGIN.matcher(origin).matches()) {
                throw new IllegalStateException("comply.web.origins entry " + (i + 1)
                        + " is not an exact https origin or http://localhost");
            }
            parsed.add(origin);
        }
        return List.copyOf(parsed);
    }
}
