package io.github.mjh5153.comply.adapters.fetch;

import java.net.UnknownHostException;

/** A DNS answer or host name the fetcher must not connect to. An UnknownHostException so OkHttp passes it through. */
public final class BlockedAddressException extends UnknownHostException {
    private static final long serialVersionUID = 1L;

    public BlockedAddressException(String message) {
        super(message);
    }
}
