package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.List;
import okhttp3.Dns;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-07", "SEC-13"})
class BlockedAddressesTest {

    private static InetAddress mapped(int a, int b, int c, int d) throws Exception {
        byte[] bytes = new byte[16];
        bytes[10] = (byte) 0xff;
        bytes[11] = (byte) 0xff;
        bytes[12] = (byte) a;
        bytes[13] = (byte) b;
        bytes[14] = (byte) c;
        bytes[15] = (byte) d;
        InetAddress address = Inet6Address.getByAddress("www.ecfr.gov", bytes, -1);
        assertThat(address).isInstanceOf(Inet6Address.class);
        return address;
    }

    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    @Tag("TEST-06")
    void ING07_SEC13_TEST06_everyPrivateLoopbackLinkLocalMetadataAndReservedClassIsBlocked() throws Exception {
        for (String blocked : List.of("0.0.0.0", "127.0.0.1", "127.255.255.254", "10.1.2.3", "172.16.0.1",
                "172.31.255.255", "192.168.1.1", "100.64.0.1", "169.254.169.254", "192.0.0.8", "198.18.0.1",
                "224.0.0.1", "240.0.0.1", "255.255.255.255", "::", "::1", "fe80::1", "fc00::1", "fd00:ec2::254",
                "ff02::1", "fec0::1", "::ffff:127.0.0.1", "::ffff:169.254.169.254", "64:ff9b::a9fe:a9fe",
                "::7f00:1", "2002:a9fe:a9fe::1")) {
            assertThat(BlockedAddresses.isBlocked(InetAddress.getByName(blocked))).as(blocked).isTrue();
        }
        for (String allowed : List.of("203.0.113.10", "8.8.8.8", "172.32.0.1", "100.128.0.1",
                "2606:4700:4700::1111", "64:ff9b::808:808")) {
            assertThat(BlockedAddresses.isBlocked(InetAddress.getByName(allowed))).as(allowed).isFalse();
        }
        // InetAddress.getByName turns ::ffff:a.b.c.d into an Inet4Address; a resolver can still hand back the
        // Inet6Address form, so build it directly.
        assertThat(BlockedAddresses.isBlocked(mapped(0xa9, 0xfe, 0xa9, 0xfe))).as("::ffff:a9fe:a9fe").isTrue();
        assertThat(BlockedAddresses.isBlocked(mapped(0x7f, 0x00, 0x00, 0x01))).as("::ffff:7f00:1").isTrue();
        assertThat(BlockedAddresses.isBlocked(mapped(0xcb, 0x00, 0x71, 0x0a))).as("::ffff:cb00:710a").isFalse();
        for (String name : List.of("localhost", "LOCALHOST.", "x.localhost", "metadata.google.internal",
                "anything.internal")) {
            assertThat(BlockedAddresses.isBlockedName(name)).as(name).isTrue();
        }
        assertThat(BlockedAddresses.isBlockedName("www.ecfr.gov")).isFalse();
    }

    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    void ING07_SEC13_validatingDnsRejectsTheWholeAnswerWhenAnyAddressIsBlocked() throws Exception {
        Dns mixed = host -> List.of(InetAddress.getByName("203.0.113.10"), InetAddress.getByName("10.0.0.1"));
        assertThatThrownBy(() -> new ValidatingDns(mixed).lookup("www.ecfr.gov"))
                .isInstanceOf(BlockedAddressException.class);
        Dns clean = host -> List.of(InetAddress.getByName("203.0.113.10"));
        assertThat(new ValidatingDns(clean).lookup("www.ecfr.gov")).hasSize(1);
        assertThatThrownBy(() -> new ValidatingDns(clean).lookup("metadata.google.internal"))
                .isInstanceOf(BlockedAddressException.class);
        assertThatThrownBy(() -> new ValidatingDns(host -> List.of()).lookup("www.ecfr.gov"))
                .isInstanceOf(java.net.UnknownHostException.class);
    }
}
