package io.github.mjh5153.comply.runtime.worker.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import java.util.Objects;

/**
 * Accepts a push only when its Authorization header is {@code Bearer <token>} and the token is a Google OIDC token
 * of the Pub/Sub push identity (the scan service account) for the worker's audience (REL-06, TB5). Everything else
 * is refused (SEC-04).
 */
@Implements({"REL-06", "SEC-01", "SEC-04"})
public final class GoogleOidcPushAuthenticator implements PushAuthenticator {
    private final GoogleOidcVerifier verifier;

    public GoogleOidcPushAuthenticator(GoogleOidcVerifier verifier) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
    }

    @Override
    public boolean accept(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return false;
        }
        return verifier.verify(authorizationHeader.substring(7)).isPresent();
    }
}
