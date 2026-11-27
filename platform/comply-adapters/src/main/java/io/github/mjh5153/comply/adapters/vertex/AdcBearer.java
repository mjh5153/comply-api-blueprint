package io.github.mjh5153.comply.adapters.vertex;

import com.google.auth.oauth2.GoogleCredentials;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;

/**
 * Application Default Credentials (the runtime service account on Cloud Run), scoped to cloud-platform. Built lazily
 * on the first call; never constructed in tests (no GCP auth in tests). Returns a fresh access token per call.
 */
@Implements({"AGT-25", "ARCH-16", "GCP-07"})
public final class AdcBearer implements Supplier<String> {
    private static final String SCOPE = "https://www.googleapis.com/auth/cloud-platform";
    private GoogleCredentials credentials;

    @Override
    public synchronized String get() {
        try {
            if (credentials == null) {
                credentials = GoogleCredentials.getApplicationDefault().createScoped(List.of(SCOPE));
            }
            credentials.refreshIfExpired();
            return credentials.getAccessToken().getTokenValue();
        } catch (IOException | RuntimeException e) {
            throw new ModelCallException(ModelCallException.Kind.UNAVAILABLE);
        }
    }

    @Override
    public String toString() {
        return "AdcBearer";
    }
}
