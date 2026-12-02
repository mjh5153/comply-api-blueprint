package io.github.mjh5153.comply.runtime.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.security.DenyAllTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.security.IdentityPlatformTenantAuthenticator;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Implements({"SEC-04", "DEC-IDP"})
class TenantAuthenticatorWiringTest {

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_identityPlatformSignInOnlyWhenTheProjectIsSetElseDenyAll() throws Exception {
        DataSource dataSource = new DriverManagerDataSource();
        Map<String, String> unset = new LinkedHashMap<>();
        unset.put("null", null);
        unset.put("empty", "");
        unset.put("blank", "   ");
        for (Map.Entry<String, String> c : unset.entrySet()) {
            TenantAuthenticator chosen = RuntimeConfiguration.tenantAuthenticatorFor(c.getValue(), dataSource);
            assertThat(chosen).as(c.getKey()).isInstanceOf(DenyAllTenantAuthenticator.class);
        }

        TenantAuthenticator configured = RuntimeConfiguration.tenantAuthenticatorFor(" comply-dev-x ", dataSource);
        assertThat(configured).isInstanceOf(IdentityPlatformTenantAuthenticator.class);
        // Refused before any key fetch or database call: no network, no connection.
        assertThat(configured.authenticate("not-a-jwt")).isEmpty();

        Method bean = RuntimeConfiguration.class.getDeclaredMethod("tenantAuthenticator", String.class,
                DataSource.class);
        assertThat(bean.getAnnotation(Bean.class)).isNotNull();
        assertThat(bean.getAnnotation(Profile.class).value()).containsExactly("!test");
        assertThat(Arrays.stream(RuntimeConfiguration.class.getDeclaredMethods())
                .filter(m -> m.getAnnotation(Bean.class) != null)
                .filter(m -> TenantAuthenticator.class.isAssignableFrom(m.getReturnType())))
                .as("exactly one TenantAuthenticator bean method").hasSize(1);
    }
}
