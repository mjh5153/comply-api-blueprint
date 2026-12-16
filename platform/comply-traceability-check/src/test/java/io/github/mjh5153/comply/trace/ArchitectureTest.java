package io.github.mjh5153.comply.trace;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.ScanExecution;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ARCH-01", "ARCH-04", "ARCH-05", "ARCH-06", "ARCH-24", "SEC-04", "TEST-11", "AC-13", "CUR-02", "SEC-09", "NG-02",
        "AGT-32", "INV-17", "NORM-13", "AGT-15", "AGT-25", "ARCH-16", "INV-10"})
class ArchitectureTest {

    static final String ROOT = "io.github.mjh5153.comply";
    static final String[] CORE_PACKAGES = {
        ROOT + ".shared..", ROOT + ".tenancy..", ROOT + ".catalog..", ROOT + ".rules..",
        ROOT + ".ingestion..", ROOT + ".review..", ROOT + ".scan..", ROOT + ".inference..",
        ROOT + ".audit..", ROOT + ".lifecycle..", ROOT + ".normalization..", ROOT + ".explanation.."
    };
    static final String ADAPTERS = ROOT + ".adapters..";
    static final String RUNTIMES = ROOT + ".runtime..";
    static final String TOOLING = ROOT + ".trace..";
    static final String OBSERVABILITY = ROOT + ".observability..";

    private static JavaClasses classes;

    @BeforeAll
    static void importPlatformClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
        // Non-vacuity guard: if a runtime jar is a Boot fat jar its classes sit under BOOT-INF and are not imported,
        // which would make every runtime rule below pass on nothing.
        for (String runtime : new String[] {
            ROOT + ".runtime.api.ComplyApiApplication",
            ROOT + ".runtime.ingestion.ComplyIngestionApplication",
            ROOT + ".runtime.worker.ComplyScanWorkerApplication"}) {
            if (!classes.contain(runtime)) {
                throw new AssertionError("ArchitectureTest did not import " + runtime
                        + ": the runtime jar on this classpath must be the plain jar (spring-boot-maven-plugin "
                        + "repackage execution needs <id>repackage</id> and classifier exec), otherwise runtime rules pass vacuously");
            }
        }
    }

    @Test
    @Tag("TEST-11")
    void TEST11_aRuleThatMatchesNoClassFailsInsteadOfPassingVacuously() {
        assertThatThrownBy(() -> noClasses().that().resideInAPackage(ROOT + ".doesnotexist..")
                .should().dependOnClassesThat().resideInAPackage("java.sql..")
                .check(classes))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("failed to check any classes");
    }

    @Test
    @Tag("ARCH-01")
    @Tag("ARCH-05")
    @Tag("ARCH-06")
    @Tag("TEST-11")
    @Tag("AC-13")
    void ARCH01_ARCH05_ARCH06_TEST11_AC13_coreHasNoFrameworkPersistenceOrAdapterDependencies() {
        noClasses().that().resideInAnyPackage(CORE_PACKAGES)
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..", "jakarta.persistence..", "org.hibernate..",
                        "com.google..", "java.net.http..", "io.opentelemetry..", "io.micrometer..",
                        "com.fasterxml..", ADAPTERS, RUNTIMES, TOOLING, OBSERVABILITY)
                .check(classes);
    }

    @Test
    @Tag("ARCH-04")
    void ARCH04_coreIsOrganizedByBoundedContextAndLayer() {
        classes().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackages(ADAPTERS, RUNTIMES, TOOLING, OBSERVABILITY)
                .and().doNotHaveFullyQualifiedName(Implements.class.getName())
                .should().resideInAnyPackage(CORE_PACKAGES)
                .andShould().resideInAnyPackage("..domain..", "..application..")
                .check(classes);
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("..application..")
                .check(classes);
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
    }

    @Test
    @Tag("ARCH-02")
    void ARCH02_portsAreInterfacesAndAdaptersNeverReachIntoRuntimes() {
        classes().that().resideInAPackage("..application.port..")
                .should().beInterfaces()
                .check(classes);
        noClasses().that().resideInAPackage(ADAPTERS)
                .should().dependOnClassesThat().resideInAPackage(RUNTIMES)
                .check(classes);
        noClasses().that().resideInAPackage(OBSERVABILITY)
                .should().dependOnClassesThat().resideInAnyPackage(ADAPTERS, RUNTIMES)
                .check(classes);
        slices().matching(ROOT + ".runtime.(*)..").should().notDependOnEachOther()
                .check(classes);
    }

    @Test
    @Tag("ARCH-05")
    @Tag("ARCH-24")
    void ARCH05_ARCH24_domainIsImmutableAndInjectionIsConstructorOnly() {
        fields().that().areDeclaredInClassesThat().resideInAPackage("..domain..")
                .should().beFinal()
                .check(classes);
        noFields().should().beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
                .orShould().beAnnotatedWith("org.springframework.beans.factory.annotation.Value")
                .orShould().beAnnotatedWith("jakarta.inject.Inject")
                .check(classes);
        classes().that().resideInAPackage("..runtime..dto..")
                .should().beAssignableTo(Record.class)
                .check(classes);
    }

    @Test
    @Tag("SEC-06")
    void SEC06_productionCodeTakesItsClockOnlyFromTheMicrosecondSystemClock() {
        // A raw Clock.systemUTC() reads nanoseconds on Linux; PostgreSQL keeps microseconds, so an idempotent repeat
        // that reads the stored row would return a different time from the first response.
        noClasses().that().doNotBelongToAnyOf(SystemClock.class)
                .should().callMethod(Clock.class, "systemUTC")
                .check(classes);
    }

    /**
     * Sanctioned homes of TenantAuthenticator implementations. Sources: the plan puts
     * DenyAllTenantAuthenticator (production) and TestTenantAuthenticator (test) in
     * runtime.api.security (plan Task 10 file list); no package is named for the Phase 4
     * Identity Platform adapter, so adapters.identity is chosen here.
     */
    static final String API_SECURITY = ROOT + ".runtime.api.security..";
    static final String IDENTITY_ADAPTER = ROOT + ".adapters.identity..";
    static final String API = ROOT + ".runtime.api..";

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_onlySanctionedTenantAuthenticatorsMayConstructAnAuthenticatedPrincipal() {
        // Limitation: reflective or MethodHandle construction is not detectable by ArchUnit and is
        // left to code review. The request-layer rule below covers framework binding into fields
        // and parameters; explicit ObjectMapper deserialization into a local variable is also
        // left to code review.
        DescribedPredicate<JavaClass> sanctionedAuthenticator = assignableTo(TenantAuthenticator.class)
                .and(resideInAnyPackage(API_SECURITY, IDENTITY_ADAPTER))
                .as("sanctioned tenant authenticators");
        noClasses().that(DescribedPredicate.not(sanctionedAuthenticator))
                .should().callConstructor(AuthenticatedPrincipal.class, TenantId.class, String.class, Set.class)
                .check(classes);
        // Limitation: a lambda or method-reference TenantAuthenticator is not a named implementing
        // class, so it escapes this location rule and is left to code review.
        classes().that().areAssignableTo(TenantAuthenticator.class).and().areNotInterfaces()
                .should().resideInAnyPackage(API_SECURITY, IDENTITY_ADAPTER)
                .check(classes);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_requestLayerNeverBindsOrAcceptsPrincipalsOrTenantIds() {
        noClasses().that().resideInAPackage("..runtime..dto..")
                .should().dependOnClassesThat().belongToAnyOf(AuthenticatedPrincipal.class)
                .check(classes);
        noFields().that().areDeclaredInClassesThat().resideInAPackage(API)
                .and().areDeclaredInClassesThat().resideOutsideOfPackage(API_SECURITY)
                .should().haveRawType(AuthenticatedPrincipal.class)
                .check(classes);
        // Rule (c) rejects TenantId-typed parameters and record components under runtime.api, so tenant identity
        // never enters the API layer as a domain type. GET /v1/me echoes the caller's own tenant id as a plain
        // String (MeResponse.tenantId); that is the one deliberate echo, and it does not use TenantId.
        codeUnits().that().areDeclaredInClassesThat().resideInAPackage(API)
                .and().areDeclaredInClassesThat().resideOutsideOfPackage(API_SECURITY)
                .should(notTakeTenantIdentityParameters())
                .check(classes);
        // API code gets the tenant only from TenantContext.requireCurrent().tenantId(); it must not
        // mint a TenantId from request data.
        noClasses().that().resideInAPackage(API).and().resideOutsideOfPackage(API_SECURITY)
                .should().callMethod(TenantId.class, "of", String.class)
                .orShould().callConstructor(TenantId.class, UUID.class)
                .check(classes);
    }

    private static ArchCondition<JavaCodeUnit> notTakeTenantIdentityParameters() {
        return new ArchCondition<>("not take AuthenticatedPrincipal or TenantId parameters") {
            @Override
            public void check(JavaCodeUnit unit, ConditionEvents events) {
                for (JavaClass type : unit.getRawParameterTypes()) {
                    if (type.isEquivalentTo(AuthenticatedPrincipal.class) || type.isEquivalentTo(TenantId.class)) {
                        events.add(SimpleConditionEvent.violated(unit,
                                unit.getFullName() + " takes a parameter of type " + type.getName()));
                    }
                }
            }
        };
    }

    @Test
    @Tag("SEC-04")
    void SEC04_noTransactionalAnnotationsInCoreAdapterOrRuntimePackages() {
        // The tenant transaction boundary is TenantScopedJdbc.inCurrentTenant only; a declarative transaction would
        // open a connection without app.tenant_id (or be rejected at run time). Meta-annotations are covered too.
        String[] transactional = {
            "org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional",
            "javax.transaction.Transactional"
        };
        String[] scope = Stream.concat(Arrays.stream(CORE_PACKAGES), Stream.of(ADAPTERS, RUNTIMES))
                .toArray(String[]::new);
        noClasses().that().resideInAnyPackage(scope)
                .should().beMetaAnnotatedWith(transactional[0])
                .orShould().beMetaAnnotatedWith(transactional[1])
                .orShould().beMetaAnnotatedWith(transactional[2])
                .check(classes);
        noMethods().that().areDeclaredInClassesThat().resideInAnyPackage(scope)
                .should().beMetaAnnotatedWith(transactional[0])
                .orShould().beMetaAnnotatedWith(transactional[1])
                .orShould().beMetaAnnotatedWith(transactional[2])
                .check(classes);
    }

    @Test
    @Tag("CUR-02")
    void CUR02_platformNeverUsesPrototypeCodeOrRawOutboundHttpClients() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .should().dependOnClassesThat().resideInAPackage("io.github.mjh5153.complyapi..")
                .check(classes);
        noClasses().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackage(ROOT + ".adapters.fetch..")
                .should().dependOnClassesThat().resideInAPackage("java.net.http..")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.HttpURLConnection")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.net.URL")
                .check(classes);
    }

    @Test
    @Tag("CUR-02")
    void CUR02_onlyTheFetcherPackageUsesOkHttp() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackage(ROOT + ".adapters.fetch..")
                .should().dependOnClassesThat().resideInAPackage("okhttp3..")
                .check(classes);
        classes().that().haveFullyQualifiedName(ROOT + ".adapters.fetch.SecureFetcher")
                .should().dependOnClassesThat().resideInAPackage("okhttp3..")
                .check(classes);
    }

    @Test
    @Tag("CUR-02")
    void CUR02_onlyTheStorePackageUsesTheGcsClient() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackage(ROOT + ".adapters.store..")
                .and().resideOutsideOfPackage(ROOT + ".runtime..")
                .should().dependOnClassesThat().resideInAPackage("com.google.cloud.storage..")
                .check(classes);
        classes().that().haveFullyQualifiedName(ROOT + ".adapters.store.GcsRawArtifactStore")
                .should().dependOnClassesThat().resideInAPackage("com.google.cloud.storage..")
                .check(classes);
    }

    /**
     * SEC-09, NG-02: no URL reaches the fetcher except through a registry definition. Only the check flow builds
     * fetch requests (from a SourceDefinition) and only it calls the fetcher; the runtimes never touch requests.
     */
    @Test
    @Tag("SEC-09")
    @Tag("NG-02")
    void SEC09_NG02_fetchesAreBuiltOnlyFromRegistryDefinitionsByTheCheckFlow() {
        String application = ROOT + ".ingestion.application";
        String fetchRequest = ROOT + ".ingestion.domain.FetchRequest";
        String sourceFetcher = application + ".port.SourceFetcher";
        // The exact signatures the rules below pin. The non-vacuity checks at the end use the same lists, so a
        // signature change fails the build instead of leaving every rule matching nothing.
        List<String> fetchParams = List.of(fetchRequest);
        List<String> ofParams = List.of(ROOT + ".ingestion.domain.SourceDefinition", "java.net.URI",
                "java.lang.String", "java.lang.String");
        List<String> constructorParams = List.of("java.net.URI", ROOT + ".ingestion.domain.AllowRule",
                "java.util.List", "int", "java.lang.String", "java.lang.String");
        noClasses().that().resideOutsideOfPackage(application + "..")
                .should().callMethod(sourceFetcher, "fetch", fetchParams.toArray(String[]::new))
                .orShould().callMethod(ROOT + ".adapters.fetch.SecureFetcher", "fetch",
                        fetchParams.toArray(String[]::new))
                .orShould().callMethod(fetchRequest, "of", ofParams.toArray(String[]::new))
                .check(classes);
        noClasses().that().doNotHaveFullyQualifiedName(fetchRequest)
                .should().callConstructor(fetchRequest, constructorParams.toArray(String[]::new))
                .check(classes);
        noClasses().that().resideInAPackage(RUNTIMES)
                .should().dependOnClassesThat().haveFullyQualifiedName(fetchRequest)
                .check(classes);
        // Owner-based rules (no parameter lists, so a signature change cannot make them pass silently, and they see
        // method references such as FetchRequest::of or fetcher::fetch as dependencies too). FetchRequest may be
        // used only by: ingestion.application (the check flow and the SourceFetcher port), ingestion.domain (where
        // it is defined) and adapters.fetch (SecureFetcher, which implements the port).
        noClasses().that().resideOutsideOfPackages(application + "..", ROOT + ".ingestion.domain..",
                        ROOT + ".adapters.fetch..")
                .should().dependOnClassesThat().haveFullyQualifiedName(fetchRequest)
                .check(classes);
        // SourceFetcher and SecureFetcher may be used only by the same application and adapters.fetch packages, plus
        // IngestionConfiguration, which wires SecureFetcher as the SourceFetcher bean.
        noClasses().that().resideOutsideOfPackages(application + "..", ROOT + ".adapters.fetch..")
                .and().doNotHaveFullyQualifiedName(ROOT + ".runtime.ingestion.IngestionConfiguration")
                .should().dependOnClassesThat().haveFullyQualifiedName(application + ".port.SourceFetcher")
                .orShould().dependOnClassesThat().haveFullyQualifiedName(ROOT + ".adapters.fetch.SecureFetcher")
                .check(classes);
        // Inside the application package only the check flow (CheckSource and its inner classes) uses them.
        noClasses().that().resideInAPackage(application + "..")
                .and().doNotHaveFullyQualifiedName(sourceFetcher)
                .and().haveNameNotMatching(application.replace(".", "\\.") + "\\.CheckSource(\\$.*)?")
                .should().dependOnClassesThat().haveFullyQualifiedName(fetchRequest)
                .orShould().dependOnClassesThat().haveFullyQualifiedName(application + ".port.SourceFetcher")
                .check(classes);
        // Non-vacuity: the flow these rules protect exists, calls the fetcher port and builds requests from a
        // registry definition. If either call is renamed or moved this fails instead of the rules passing on nothing.
        // The calls live in CheckSource's inner Attempt class, so the whole nest is examined.
        var checkFlow = classes.stream()
                .filter(c -> c.getName().matches(application.replace(".", "\\.") + "\\.CheckSource(\\$.*)?"))
                .toList();
        org.assertj.core.api.Assertions.assertThat(checkFlow).as("CheckSource and its inner classes").isNotEmpty();
        org.assertj.core.api.Assertions.assertThat(checkFlow)
                .as("the check flow calls SourceFetcher.fetch(FetchRequest)")
                .anyMatch(c -> c.getMethodCallsFromSelf().stream().anyMatch(call ->
                        call.getTargetOwner().getName().equals(sourceFetcher) && call.getName().equals("fetch")
                                && parameterNames(call.getTarget().getRawParameterTypes()).equals(fetchParams)));
        org.assertj.core.api.Assertions.assertThat(checkFlow)
                .as("the check flow builds requests with FetchRequest.of(SourceDefinition, URI, String, String)")
                .anyMatch(c -> c.getMethodCallsFromSelf().stream().anyMatch(call ->
                        call.getTargetOwner().getName().equals(fetchRequest) && call.getName().equals("of")
                                && parameterNames(call.getTarget().getRawParameterTypes()).equals(ofParams)));
        org.assertj.core.api.Assertions.assertThat(classes.get(fetchRequest).getConstructors())
                .as("FetchRequest still has the constructor the private-constructor rule pins")
                .anyMatch(constructor -> parameterNames(constructor.getRawParameterTypes())
                        .equals(constructorParams));
    }

    @Test
    @Tag("AGT-32")
    @Tag("INV-17")
    @Tag("NORM-13")
    @Tag("AGT-15")
    void AGT32_INV17_NORM13_AGT15_inferenceHasNoPathToPublicationJdbcOrThePublisherPool() {
        noClasses().that().resideInAnyPackage(ROOT + ".inference..", ROOT + ".adapters.inference..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".adapters.jdbc..", "java.sql..",
                        "javax.sql..", "org.springframework.jdbc..")
                .orShould().dependOnClassesThat().haveFullyQualifiedName(ROOT + ".review.application.PublicationService")
                .orShould().dependOnClassesThat()
                .haveFullyQualifiedName(ROOT + ".review.application.port.PublicationTx")
                .orShould().dependOnClassesThat()
                .haveFullyQualifiedName(ROOT + ".review.application.port.PublicationRepository")
                .check(classes);
    }

    @Test
    @Tag("AGT-25")
    @Tag("ARCH-16")
    void AGT25_ARCH16_onlyTheWorkflowCallsTheModelAndTheVertexAdapterHasNoJdbc() {
        // AgentWorkflow's own nested classes (Run, Call) make the model call, so they are part of the workflow.
        String workflow = ROOT + ".inference.application.AgentWorkflow";
        DescribedPredicate<JavaClass> inWorkflow = new DescribedPredicate<>("AgentWorkflow or a class nested in it") {
            @Override
            public boolean test(JavaClass c) {
                return c.getName().equals(workflow) || c.getName().startsWith(workflow + "$");
            }
        };
        noClasses().that(DescribedPredicate.not(inWorkflow))
                .and().resideOutsideOfPackages(ROOT + ".adapters.vertex..", ROOT + ".inference.application.port..")
                .and().doNotHaveFullyQualifiedName(ROOT + ".runtime.api.config.AiConfiguration")
                // The explanation use case makes a tool-less, credential-less model call (human ruling 2026-11-29).
                .and().doNotHaveFullyQualifiedName(ROOT + ".explanation.application.ExplainScan")
                .and().doNotHaveFullyQualifiedName(ROOT + ".runtime.api.config.ExplanationConfiguration")
                .should().dependOnClassesThat()
                .haveFullyQualifiedName(ROOT + ".inference.application.port.ModelGateway")
                .check(classes);
        noClasses().that().resideInAPackage(ROOT + ".adapters.vertex..")
                .should().dependOnClassesThat().resideInAnyPackage("java.sql..", "javax.sql..",
                        "org.springframework.jdbc..", ROOT + ".adapters.jdbc..")
                .check(classes);
    }

    @Test
    @Tag("NG-10")
    @Tag("NG-03")
    void NG10_NG03_scanHasNoPathToIngestionNormalizationOrFetching() {
        noClasses().that().resideInAnyPackage(ROOT + ".scan..", ROOT + ".rules..", ROOT + ".runtime.worker..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".ingestion..", ROOT + ".normalization..",
                        ROOT + ".adapters.fetch..", ROOT + ".adapters.normalize..", "okhttp3..")
                .check(classes);
    }

    /** SEC-05: scan context and scope live only in Cloud SQL under RLS; nothing on the scan path reaches the bucket. */
    @Test
    @Tag("SEC-05")
    void SEC05_scanContextAndScopeNeverReachTheObjectStore() {
        noClasses().that().resideInAnyPackage(ROOT + ".scan..", ROOT + ".rules..", ROOT + ".runtime.worker..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".adapters.store..",
                        "com.google.cloud.storage..")
                .check(classes);
    }

    /**
     * INV-10: an explanation is a derived copy. Its package never inserts a scan result and never touches scan state,
     * so it cannot change a result row, its hash or the scan lifecycle.
     */
    @Test
    @Tag("INV-10")
    void INV10_explanationNeverWritesResultsOrDrivesScanState() {
        noClasses().that().resideInAPackage(ROOT + ".explanation..")
                .should().callMethod(ScanResultRepository.class, "insert", ScanResult.class)
                .orShould().dependOnClassesThat().belongToAnyOf(ScanState.class, ScanExecution.class)
                .check(classes);
    }

    /** The disposition core reaches the database only through its ports (DEC-DISPOSER-ROLE, ARCH-01). */
    @Test
    @Tag("ARCH-01")
    void ARCH01_lifecycleHasNoSqlOrSpringDependency() {
        noClasses().that().resideInAPackage(ROOT + ".lifecycle..")
                .should().dependOnClassesThat().resideInAnyPackage("javax.sql..", "java.sql..",
                        "org.springframework..")
                .check(classes);
    }

    /** The disposition core knows no other bounded context; contexts reach it, never the reverse (ARCH-01). */
    @Test
    @Tag("ARCH-01")
    void ARCH01_lifecycleDoesNotDependOnScanExplanationOrInference() {
        noClasses().that().resideInAPackage(ROOT + ".lifecycle..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".scan..", ROOT + ".explanation..",
                        ROOT + ".inference..")
                .check(classes);
    }

    private static List<String> parameterNames(List<JavaClass> types) {
        return types.stream().map(JavaClass::getName).toList();
    }
}
