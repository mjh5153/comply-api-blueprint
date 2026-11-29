package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.web.TenantStatusInterceptor;
import io.github.mjh5153.comply.lifecycle.application.ActiveTenantCheck;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Refuses tenant requests once deletion was requested (DATA-15); the operator's admin paths stay open. */
@Configuration(proxyBeanMethods = false)
@Implements({"DATA-15"})
public class TenantStatusConfiguration {
    @Bean
    ActiveTenantCheck activeTenantCheck(TenantDirectory directory) {
        return new ActiveTenantCheck(directory);
    }

    @Bean
    WebMvcConfigurer tenantStatusInterceptorConfigurer(ActiveTenantCheck check) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new TenantStatusInterceptor(check)).addPathPatterns("/v1/**")
                        .excludePathPatterns("/v1/admin/**");
            }
        };
    }
}
