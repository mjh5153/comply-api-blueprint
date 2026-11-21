package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ApiTestDatabase.DB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.adapters.jdbc.TenantScopedJdbc;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Boots the real application context and checks the Task 10 transaction contract holds under Spring Boot. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiContextIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    DataSource dataSource;

    @Autowired
    PlatformTransactionManager bootTransactionManager;

    @Autowired
    TenantScopedJdbc scoped;

    @Autowired
    TenantDirectory directory;

    AuthenticatedPrincipal activeTenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return new AuthenticatedPrincipal(id, "sub-ref-a", Set.of());
    }

    @Test
    @Tag("SEC-04")
    void SEC04_oneDataSourceIsSharedAndBootsTransactionManagerCoexistsWithTheTenantAdapters() {
        assertThat(context.getBeansOfType(DataSource.class)).hasSize(1).containsValue(dataSource);
        assertThat(ReflectionTestUtils.getField(scoped, "dataSource")).isSameAs(dataSource);
        assertThat(context.getBeansOfType(PlatformTransactionManager.class)).hasSize(1)
                .containsValue(bootTransactionManager);
        assertThat(bootTransactionManager).isInstanceOf(DataSourceTransactionManager.class);
        assertThat(((DataSourceTransactionManager) bootTransactionManager).getDataSource()).isSameAs(dataSource);
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aBootRequiresNewTransactionInsideATenantTransactionIsRejected() {
        AuthenticatedPrincipal principal = activeTenant();
        TransactionTemplate requiresNew = new TransactionTemplate(bootTransactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        assertThatThrownBy(() -> TenantContext.callAs(principal, () -> scoped.inCurrentTenant(
                () -> requiresNew.execute(status -> directory.statusOf(principal.tenantId())))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("tenant-bound writes must run inside a tenant transaction");
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aBootRequiredTransactionInsideATenantTransactionJoinsAndSucceeds() {
        AuthenticatedPrincipal principal = activeTenant();
        TransactionTemplate required = new TransactionTemplate(bootTransactionManager);
        required.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        Optional<TenantStatus> status = TenantContext.callAs(principal, () -> scoped.inCurrentTenant(
                () -> required.execute(s -> directory.statusOf(principal.tenantId()))));

        assertThat(status).contains(TenantStatus.ACTIVE);
    }
}
