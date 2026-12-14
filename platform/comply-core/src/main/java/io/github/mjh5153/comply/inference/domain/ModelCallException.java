package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Thrown by ModelGateway adapters; message-free (OBS-03). A failed HTTP reply also carries its status and the
 * provider's status code (an upper-case enum name such as NOT_FOUND), never any text from the reply (RGW-OPS-02).
 */
@Implements({"INV-20", "OBS-03", "RGW-OPS-02"})
public final class ModelCallException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private static final Pattern PROVIDER_STATUS = Pattern.compile("[A-Z][A-Z_]{0,63}");

    public enum Kind { TIMEOUT, RATE_LIMITED, UNAVAILABLE, INVALID_RESPONSE, OVERSIZE }

    private final Kind kind;
    private final int httpStatus;
    private final String providerStatus;

    public ModelCallException(Kind kind) {
        this(kind, 0, null);
    }

    /** httpStatus 0 means no HTTP reply; a providerStatus that is not an upper-case enum name becomes UNKNOWN. */
    public ModelCallException(Kind kind, int httpStatus, String providerStatus) {
        super(null, null, false, false);
        this.kind = Objects.requireNonNull(kind, "kind");
        if (httpStatus != 0 && (httpStatus < 100 || httpStatus > 599)) {
            throw new IllegalArgumentException("httpStatus out of range");
        }
        this.httpStatus = httpStatus;
        this.providerStatus = httpStatus == 0 ? null
                : providerStatus != null && PROVIDER_STATUS.matcher(providerStatus).matches() ? providerStatus
                : "UNKNOWN";
    }

    public Kind kind() {
        return kind;
    }

    /** The HTTP status of the failed reply, or 0 when the call got no HTTP reply. */
    public int httpStatus() {
        return httpStatus;
    }

    /** The provider's status code from the reply, UNKNOWN when it had none, or null when there was no reply. */
    public String providerStatus() {
        return providerStatus;
    }

    public FailReason reason() {
        return kind == Kind.TIMEOUT ? FailReason.MODEL_TIMEOUT : FailReason.MODEL_ERROR;
    }
}
