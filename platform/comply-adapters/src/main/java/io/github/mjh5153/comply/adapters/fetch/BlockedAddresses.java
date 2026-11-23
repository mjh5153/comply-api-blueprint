package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Addresses and names the fetcher never connects to (SEC-13, ING-07): unspecified, loopback, private, carrier-grade
 * NAT, link-local (including the cloud metadata address), IETF protocol assignments, benchmarking, multicast and
 * reserved ranges, plus IPv4 embedded in IPv6 (mapped, compatible, NAT64, 6to4). Documentation ranges are allowed.
 */
@Implements({"SEC-13", "ING-07"})
public final class BlockedAddresses {
    private record Cidr(byte[] network, int prefix) {
        boolean contains(byte[] address) {
            if (address.length != network.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xff << (8 - rest)) & 0xff;
            return (address[full] & mask) == (network[full] & mask);
        }
    }

    private static final List<Cidr> BLOCKED = List.of(
            cidr("0.0.0.0", 8), cidr("10.0.0.0", 8), cidr("100.64.0.0", 10), cidr("127.0.0.0", 8),
            cidr("169.254.0.0", 16), cidr("172.16.0.0", 12), cidr("192.0.0.0", 24), cidr("192.168.0.0", 16),
            cidr("198.18.0.0", 15), cidr("224.0.0.0", 4), cidr("240.0.0.0", 4),
            cidr("::", 128), cidr("::1", 128), cidr("fe80::", 10), cidr("fec0::", 10), cidr("fc00::", 7),
            cidr("ff00::", 8));
    private static final Cidr V4_COMPATIBLE = cidr("::", 96);
    // Built from bytes: InetAddress.getByName("::ffff:0:0") would return a 4-byte IPv4 address.
    private static final Cidr V4_MAPPED = new Cidr(new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff,
            0, 0, 0, 0}, 96);
    private static final Cidr NAT64 = cidr("64:ff9b::", 96);
    private static final Cidr SIX_TO_FOUR = cidr("2002::", 16);

    private BlockedAddresses() {
    }

    public static boolean isBlocked(InetAddress address) {
        byte[] bytes = address.getAddress();
        for (Cidr cidr : BLOCKED) {
            if (cidr.contains(bytes)) {
                return true;
            }
        }
        if (address instanceof Inet6Address) {
            if (V4_COMPATIBLE.contains(bytes) || V4_MAPPED.contains(bytes) || NAT64.contains(bytes)) {
                return isBlocked(v4(Arrays.copyOfRange(bytes, 12, 16)));
            }
            if (SIX_TO_FOUR.contains(bytes)) {
                return isBlocked(v4(Arrays.copyOfRange(bytes, 2, 6)));
            }
        }
        return false;
    }

    public static boolean isBlockedName(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        return name.equals("localhost") || name.endsWith(".localhost") || name.endsWith(".internal");
    }

    private static InetAddress v4(byte[] bytes) {
        try {
            return Inet4Address.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cidr cidr(String literal, int prefix) {
        try {
            return new Cidr(InetAddress.getByName(literal).getAddress(), prefix);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
