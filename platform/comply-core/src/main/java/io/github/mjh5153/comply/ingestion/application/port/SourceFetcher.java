package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;

/** The only way core reaches the network. The adapter is the only outbound HTTP path in the platform (SEC-09). */
@Implements({"ING-06", "SEC-09"})
public interface SourceFetcher {
    FetchResult fetch(FetchRequest request) throws FetchFailedException;
}
