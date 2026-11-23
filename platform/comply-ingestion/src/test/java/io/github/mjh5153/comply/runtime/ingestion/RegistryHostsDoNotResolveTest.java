package io.github.mjh5153.comply.runtime.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Implements({"TEST-16", "PRE-06"})
class RegistryHostsDoNotResolveTest {
    private static final Pattern HOST = Pattern.compile("(?m)^\\s*host:\\s*(\\S+)\\s*$");

    @Test
    @Tag("TEST-16")
    @Tag("PRE-06")
    void TEST16_PRE06_everyProductionRegistryHostFailsToResolveInTheTestJvm() throws Exception {
        List<String> hosts = new ArrayList<>();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:sources/*.yaml")) {
            Matcher matcher = HOST.matcher(new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            while (matcher.find()) {
                hosts.add(matcher.group(1));
            }
        }
        // Proves the checked-in hosts file was loaded: this name exists nowhere else.
        assertThat(InetAddress.getByName("comply-test-hosts-sentinel.invalid").getHostAddress()).isEqualTo("127.0.0.1");
        assertThat(hosts).as("hosts read from the production registry").contains("www.ecfr.gov");
        for (String host : hosts) {
            assertThatThrownBy(() -> InetAddress.getByName(host)).as(host).isInstanceOf(UnknownHostException.class);
        }
    }
}
