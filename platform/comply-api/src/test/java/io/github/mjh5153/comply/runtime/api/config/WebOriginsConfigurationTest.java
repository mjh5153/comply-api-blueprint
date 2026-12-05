package io.github.mjh5153.comply.runtime.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RGW-API-08"})
class WebOriginsConfigurationTest {
    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_onlyExactHttpsOriginsOrLocalhostAreAccepted() {
        assertThat(WebOriginsConfiguration.parse("")).isEmpty();
        assertThat(WebOriginsConfiguration.parse("  ")).isEmpty();
        assertThat(WebOriginsConfiguration.parse(null)).isEmpty();
        assertThat(WebOriginsConfiguration.parse(" https://workbench.example.test , http://localhost:4200,https://a.example.test:8443"))
                .containsExactly("https://workbench.example.test", "http://localhost:4200", "https://a.example.test:8443");
        for (String bad : List.of("*", "https://*.example.test", "http://workbench.example.test",
                "https://workbench.example.test/", "https://Workbench.example.test", "https://evil.example.test x",
                "https://-x.example.test", "null", "http://localhost.evil.example.test")) {
            assertThatThrownBy(() -> WebOriginsConfiguration.parse("https://ok.example.test," + bad)).as(bad)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("entry 2")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("evil", "Workbench", "*"));
        }
        assertThat(WebOriginsConfiguration.CORS_ORDER)
                .isGreaterThan(RuntimeConfiguration.REQUEST_LOGGING_ORDER)
                .isLessThan(RuntimeConfiguration.BODY_GUARD_ORDER)
                .isLessThan(RuntimeConfiguration.AUTHENTICATION_ORDER);
    }
}
