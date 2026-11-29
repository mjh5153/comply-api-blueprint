package io.github.mjh5153.comply.lifecycle.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.lifecycle.domain.TombstoneTarget;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One tenant, inside {@link DisposalStore#withTenantLock}: every call shares that transaction. */
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "DATA-28", "INV-14"})
public interface TenantDisposal {
    TenantStatus status();

    /** The tenant's unreleased legal hold, if any. */
    Optional<LegalHold> activeHold();

    /** One hold of this tenant by id, released or not (INV-14). */
    Optional<LegalHold> hold(java.util.UUID holdId);

    long deleteExpiredOutbox(Instant publishedBefore);

    long deleteExpiredIdempotencyKeys(Instant createdBefore);

    long deleteExpiredExplanations(Instant createdBefore);

    /** Deletes usage rows of months strictly before {@code before}. */
    long deleteExpiredUsage(YearMonth before);

    /** Ids of terminal scans whose end lies before the cutoff. */
    List<UUID> terminalScansEndedBefore(Instant cutoff);

    /** Deletes the scan and everything that hangs off it. */
    void deleteScan(UUID scanId);

    /** Superseded scope versions older than the cutoff that no scan or later record still pins. */
    List<UUID> disposableScopeVersions(Instant supersededBefore);

    void deleteScopeVersion(UUID scopeVersionId);

    /** Superseded context versions older than the cutoff that no scan or scope version still pins. */
    List<UUID> disposableContextVersions(Instant supersededBefore);

    void deleteContextVersion(UUID contextVersionId);

    /** Records that a record was disposed: ids only (DATA-28). */
    void tombstone(TombstoneTarget target, Instant at, String actorRef);

    boolean hasActiveScans();

    Optional<TenantDeletion> deletion();

    void saveDeletion(TenantDeletion deletion);

    long purge(DisposalStep step);

    long auditEventCount();

    void insertHold(LegalHold hold);

    void releaseHold(UUID holdId, Instant at, String actorRef);

    void markDeletionRequested();

    /** One audit event in the tenant's own audit log; attributes carry targetType, targetRef and optional targetVersion. */
    void audit(String action, String actorRef, Instant at, Map<String, String> attributes);
}
