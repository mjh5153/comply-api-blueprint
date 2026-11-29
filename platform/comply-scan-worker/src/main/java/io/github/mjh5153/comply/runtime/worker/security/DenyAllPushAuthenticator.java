package io.github.mjh5153.comply.runtime.worker.security;

import io.github.mjh5153.comply.Implements;

/** The default until the Pub/Sub token verifier exists: no push is accepted, so an unconfigured worker acts on nothing. */
@Implements({"REL-06", "SEC-01"})
public final class DenyAllPushAuthenticator implements PushAuthenticator {
    @Override
    public boolean accept(String authorizationHeader) {
        return false;
    }
}
