package io.github.mjh5153.comply.trace;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ARCH-01", "ARCH-04", "ARCH-05", "ARCH-06", "ARCH-24", "TEST-11", "AC-13", "CUR-02"})
class ArchitectureTest {

    static final String ROOT = "io.github.mjh5153.comply";
    static final String[] CORE_PACKAGES = {
        ROOT + ".shared..", ROOT + ".tenancy..", ROOT + ".catalog..", ROOT + ".rules..",
        ROOT + ".ingestion..", ROOT + ".review..", ROOT + ".scan..", ROOT + ".inference..",
        ROOT + ".audit..", ROOT + ".lifecycle.."
    };
    static final String ADAPTERS = ROOT + ".adapters..";
    static final String RUNTIMES = ROOT + ".runtime..";
    static final String TOOLING = ROOT + ".trace..";

    private static JavaClasses classes;

    @BeforeAll
    static void importPlatformClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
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
                        "com.fasterxml..", ADAPTERS, RUNTIMES, TOOLING)
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    @Tag("ARCH-04")
    void ARCH04_coreIsOrganizedByBoundedContextAndLayer() {
        classes().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackages(ADAPTERS, RUNTIMES, TOOLING)
                .and().doNotHaveFullyQualifiedName(Implements.class.getName())
                .should().resideInAnyPackage(CORE_PACKAGES)
                .andShould().resideInAnyPackage("..domain..", "..application..")
                .allowEmptyShould(true)
                .check(classes);
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("..application..")
                .allowEmptyShould(true)
                .check(classes);
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
    }

    @Test
    @Tag("ARCH-02")
    void ARCH02_portsAreInterfacesAndAdaptersNeverReachIntoRuntimes() {
        classes().that().resideInAPackage("..application.port..")
                .should().beInterfaces()
                .allowEmptyShould(true)
                .check(classes);
        noClasses().that().resideInAPackage(ADAPTERS)
                .should().dependOnClassesThat().resideInAPackage(RUNTIMES)
                .allowEmptyShould(true)
                .check(classes);
        slices().matching(ROOT + ".runtime.(*)..").should().notDependOnEachOther()
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    @Tag("ARCH-05")
    @Tag("ARCH-24")
    void ARCH05_ARCH24_domainIsImmutableAndInjectionIsConstructorOnly() {
        fields().that().areDeclaredInClassesThat().resideInAPackage("..domain..")
                .should().beFinal()
                .allowEmptyShould(true)
                .check(classes);
        noFields().should().beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
                .orShould().beAnnotatedWith("org.springframework.beans.factory.annotation.Value")
                .orShould().beAnnotatedWith("jakarta.inject.Inject")
                .allowEmptyShould(true)
                .check(classes);
        classes().that().resideInAPackage("..runtime..dto..")
                .should().beAssignableTo(Record.class)
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_onlyTenantAuthenticatorsMayConstructAnAuthenticatedPrincipal() {
        noClasses().that().areNotAssignableTo(TenantAuthenticator.class)
                .should().callConstructor(AuthenticatedPrincipal.class, TenantId.class, String.class, Set.class)
                .allowEmptyShould(true)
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
}
