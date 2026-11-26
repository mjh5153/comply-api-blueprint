package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import java.util.function.Function;

/** One SERIALIZABLE transaction under the publisher role (NORM-15, AGT-29). Rolls back on any exception. */
@Implements({"NORM-15", "AGT-29"})
public interface PublicationRepository {
    <T> T inTransaction(Function<PublicationTx, T> work);
}
