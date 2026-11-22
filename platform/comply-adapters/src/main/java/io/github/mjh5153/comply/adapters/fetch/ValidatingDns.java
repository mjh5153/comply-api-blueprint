package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import okhttp3.Dns;

/**
 * Resolves once and rejects the whole answer if any address is blocked. OkHttp connects only to the addresses this
 * returns, so there is no second resolution between the check and the connection (SEC-13, ING-07). TLS still checks
 * the certificate against the host name.
 */
@Implements({"SEC-13", "ING-07"})
public final class ValidatingDns implements Dns {
    private final Dns delegate;

    public ValidatingDns(Dns delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        if (BlockedAddresses.isBlockedName(hostname)) {
            throw new BlockedAddressException("blocked host name " + hostname);
        }
        List<InetAddress> addresses = delegate.lookup(hostname);
        if (addresses.isEmpty()) {
            throw new UnknownHostException("no addresses for " + hostname);
        }
        for (InetAddress address : addresses) {
            if (BlockedAddresses.isBlocked(address)) {
                throw new BlockedAddressException(hostname + " resolved to a blocked address");
            }
        }
        return List.copyOf(addresses);
    }
}
