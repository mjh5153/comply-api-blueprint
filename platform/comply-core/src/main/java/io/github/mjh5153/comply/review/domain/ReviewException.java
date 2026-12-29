package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import java.util.Objects;

/** The message is the code only: never document text, SQL or a cause's message (OBS-03). */
@Implements({"SCAN-23", "AC-06", "OBS-03"})
public final class ReviewException extends RuntimeException {
    private final ReviewErrorCode code;
    private final CatalogVersionId catalogVersionId;

    public ReviewException(ReviewErrorCode code) {
        this(code, (Throwable) null);
    }

    public ReviewException(ReviewErrorCode code, Throwable cause) {
        super(Objects.requireNonNull(code, "code").name(), cause);
        this.code = code;
        this.catalogVersionId = null;
    }

    /** A refusal that names the catalog version it concerns (RKG-22: a published draft's preview). */
    public ReviewException(ReviewErrorCode code, CatalogVersionId catalogVersionId) {
        super(Objects.requireNonNull(code, "code").name());
        this.code = code;
        this.catalogVersionId = catalogVersionId;
    }

    /** The catalog version the refusal names, or null. */
    public CatalogVersionId catalogVersionId() {
        return catalogVersionId;
    }

    public ReviewErrorCode code() {
        return code;
    }
}
