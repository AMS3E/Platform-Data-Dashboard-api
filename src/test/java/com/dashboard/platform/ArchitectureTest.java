package com.dashboard.platform;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Entity;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

/** Enforces the mandatory MVC layering (decision ADR-020 / master prompt section 8). */
@AnalyzeClasses(packages = "com.dashboard.platform", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllersAreClassesInControllerPackages = classes()
            .that().areAnnotatedWith(RestController.class)
            .should().resideInAPackage("..controller..")
            .andShould().notBeInterfaces();

    @ArchTest
    static final ArchRule controllersDoNotUseRepositoriesEntitiesOrServiceImplementations = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..service.impl..")
            .orShould().dependOnClassesThat().areAnnotatedWith(Entity.class);

    @ArchTest
    static final ArchRule repositoriesAreInterfaces = classes()
            .that().areAssignableTo(Repository.class)
            .should().beInterfaces()
            .andShould().resideInAPackage("..repository..");

    @ArchTest
    static final ArchRule entitiesLiveInEntityPackages = classes()
            .that().areAnnotatedWith(Entity.class)
            .should().resideInAPackage("..entity..");

    @ArchTest
    static final ArchRule entitiesDoNotDependOnServicesOrControllers = noClasses()
            .that().resideInAPackage("..entity..")
            .should().dependOnClassesThat().resideInAnyPackage("..service..", "..controller..");

    @ArchTest
    static final ArchRule mappersAreInterfaces = classes()
            .that().resideInAPackage("..mapper..").and().haveSimpleNameEndingWith("Mapper")
            .should().beInterfaces();

    @ArchTest
    static final ArchRule serviceContractsAreInterfaces = classes()
            .that().resideInAPackage("..service").and().haveSimpleNameEndingWith("Service")
            .should().beInterfaces();

    @ArchTest
    static final ArchRule serviceImplementationsAreClassesInImplPackages = classes()
            .that().areAnnotatedWith(Service.class)
            .should().resideInAPackage("..service.impl..")
            .andShould().haveSimpleNameEndingWith("Impl");

    @ArchTest
    static final ArchRule dtosAreRecords = classes()
            .that().resideInAnyPackage("..dto.request..", "..dto.response..")
            .should().beRecords();

    @ArchTest
    static final ArchRule repositoriesAreOnlyUsedByServiceImplementationsAndSchedulers = classes()
            .that().areAssignableTo(Repository.class)
            .should().onlyBeAccessed().byAnyPackage("..service.impl..", "..repository..", "..scheduler..",
                    "..support..");

    @ArchTest
    static final ArchRule noKeycloakAnywhere = noClasses()
            .should().dependOnClassesThat().resideInAnyPackage("org.keycloak..");
}
