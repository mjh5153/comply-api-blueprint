package io.github.mjh5153.comply.adapters.vertex;

import io.github.mjh5153.comply.Implements;

/** One HTTPS POST to Vertex AI. Implemented in adapters.fetch, the only package allowed to use OkHttp (CUR-02). */
@Implements({"GCP-07", "INV-20"})
public interface VertexTransport {
    int MAX_RESPONSE_BYTES = 262_144;

    /**
     * Returns the status and body for any HTTP status. Throws ModelCallException TIMEOUT when the call times out,
     * OVERSIZE when the body exceeds MAX_RESPONSE_BYTES, and UNAVAILABLE on any other I/O failure.
     */
    Reply post(String path, String bearer, String jsonBody);

    record Reply(int status, String body) {
        @Override
        public String toString() {
            return "Reply[status=" + status + "]";
        }
    }
}
