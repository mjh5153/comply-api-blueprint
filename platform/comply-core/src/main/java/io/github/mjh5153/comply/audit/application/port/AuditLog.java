package io.github.mjh5153.comply.audit.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;

/** Append-only; adapters route by Scope (shared catalog vs tenant). No update or delete exists. */
@Implements({"OBS-25"})
public interface AuditLog {
    void append(AuditEvent event);
}
