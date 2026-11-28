package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanRequested;

/** The wire form of scan.requested (DATA-38, TEST-12). decode throws ScanMessageRejected for a message it refuses. */
@Implements({"DATA-38", "TEST-12"})
public interface ScanMessageCodec {
    String encode(ScanRequested message);

    ScanRequested decode(String json);
}
