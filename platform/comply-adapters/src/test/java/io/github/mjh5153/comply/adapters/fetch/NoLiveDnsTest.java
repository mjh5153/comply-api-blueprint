package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-16", "PRE-06"})
class NoLiveDnsTest {

    @Test
    @Tag("TEST-16")
    @Tag("PRE-06")
    void TEST16_PRE06_aRealRegistryHostDoesNotResolveInTheTestJvm() throws Exception {
        assertThatThrownBy(() -> InetAddress.getByName("www.ecfr.gov")).isInstanceOf(UnknownHostException.class);
        assertThat(InetAddress.getByName("localhost").isLoopbackAddress()).isTrue();
        // Proves the checked-in hosts file was loaded: this name exists nowhere else.
        assertThat(InetAddress.getByName("comply-test-hosts-sentinel.invalid").getHostAddress()).isEqualTo("127.0.0.1");
    }
}
