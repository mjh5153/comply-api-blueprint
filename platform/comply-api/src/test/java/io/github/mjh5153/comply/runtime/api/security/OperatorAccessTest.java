package io.github.mjh5153.comply.runtime.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SCAN-23"})
class OperatorAccessTest {
    static final TenantId OPERATOR = TenantId.of("0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a");

    static AuthenticatedPrincipal principal(TenantId tenant, String... roles) {
        return new AuthenticatedPrincipal(tenant, "alice", Set.of(roles));
    }

    static ReviewErrorCode codeOf(Runnable call) {
        try {
            call.run();
        } catch (ReviewException e) {
            return e.code();
        }
        throw new AssertionError("expected a ReviewException");
    }

    @Test
    @Tag("SCAN-23")
    void SCAN23_onlyTheConfiguredOperatorTenantActsAndUnknownRolesAreIgnored() {
        OperatorAccess access = new OperatorAccess(OPERATOR.value().toString());

        ReviewActor actor = access.actorFor(principal(OPERATOR, "CATALOG_REVIEWER", "analyst", "catalog_publisher"));
        assertThat(actor.subjectRef()).isEqualTo("alice");
        assertThat(actor.roles()).containsExactly(ReviewRole.CATALOG_REVIEWER);

        TenantId other = new TenantId(UUID.randomUUID());
        assertThat(codeOf(() -> access.actorFor(principal(other, "CATALOG_REVIEWER")))).isEqualTo(ReviewErrorCode.NOT_OPERATOR);
        for (String configured : Arrays.asList(null, "", "  ", "not-a-uuid")) {
            assertThat(codeOf(() -> new OperatorAccess(configured).actorFor(principal(OPERATOR, "CATALOG_REVIEWER"))))
                    .as(String.valueOf(configured)).isEqualTo(ReviewErrorCode.NOT_OPERATOR);
        }
    }
}
