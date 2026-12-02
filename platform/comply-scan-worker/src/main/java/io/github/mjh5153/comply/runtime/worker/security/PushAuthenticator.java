package io.github.mjh5153.comply.runtime.worker.security;

import io.github.mjh5153.comply.Implements;

/**
 * Decides whether a push request comes from the Pub/Sub subscription (REL-06). It sees only the Authorization header
 * value and must fail closed: null, blank, malformed or unverifiable gives false. {@link GoogleOidcPushAuthenticator}
 * verifies the Pub/Sub OIDC token when the push settings are set; otherwise {@link DenyAllPushAuthenticator} refuses
 * everything.
 */
@Implements({"REL-06", "SEC-01"})
public interface PushAuthenticator {
    boolean accept(String authorizationHeader);
}
