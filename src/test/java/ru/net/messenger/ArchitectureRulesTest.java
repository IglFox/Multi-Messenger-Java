package ru.net.messenger;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(
        packages = "ru.net.messenger",
        importOptions = ImportOption.DoNotIncludeTests.class
)
class ArchitectureRulesTest {

    @ArchTest
    static final ArchRule connector_should_not_depend_on_repo =
            noClasses()
                    .that().resideInAPackage("ru.net.messenger.connector..")
                    .should().dependOnClassesThat().resideInAPackage("ru.net.messenger.repo..");

    @ArchTest
    static final ArchRule connector_should_not_depend_on_web =
            noClasses()
                    .that().resideInAPackage("ru.net.messenger.connector..")
                    .should().dependOnClassesThat().resideInAPackage("ru.net.messenger.web..");

    @ArchTest
    static final ArchRule connector_should_not_depend_on_jpa =
            noClasses()
                    .that().resideInAPackage("ru.net.messenger.connector..")
                    .should().dependOnClassesThat().resideInAPackage("jakarta.persistence..");

    @ArchTest
    static final ArchRule web_should_not_depend_directly_on_connector =
            noClasses()
                    .that().resideInAPackage("ru.net.messenger.web..")
                    .should().dependOnClassesThat().resideInAPackage("ru.net.messenger.connector..");

    @ArchTest
    static final ArchRule service_should_not_depend_on_specific_connector_implementations =
            noClasses()
                    .that().resideInAPackage("ru.net.messenger.service..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "ru.net.messenger.connector.telegram..",
                            "ru.net.messenger.connector.mattermost..",
                            "ru.net.messenger.connector.email.."
                    );
}
