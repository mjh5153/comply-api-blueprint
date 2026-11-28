package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanRequested;

/** The wire form of scan.requested (DATA-38, TEST-12). */
@Implements({"DATA-38", "TEST-12"})
public interface ScanMessageCodec {
    enum Reason { MALFORMED, UNKNOWN_MAJOR, MISSING_MEMBER }

    /** A message that cannot be accepted. It carries the reason only, never the input. */
    final class Rejected extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final Reason reason;

        public Rejected(Reason reason) {
            super(reason.name(), null, false, false);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    String encode(ScanRequested message);

    ScanRequested decode(String json);
}
