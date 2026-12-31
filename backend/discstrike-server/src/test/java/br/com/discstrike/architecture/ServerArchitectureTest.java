package br.com.discstrike.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeTests;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Rules allow empty packages because most modules do not exist yet; they apply as soon as code is added. */
@AnalyzeClasses(packages = "br.com.discstrike", importOptions = DoNotIncludeTests.class)
class ServerArchitectureTest {

    @ArchTest
    static final ArchRule domainHasNoFrameworks = noClasses()
            .that().resideInAPackage("br.com.discstrike.*.domain..")
            .should().dependOnClassesThat().resideOutsideOfPackages(
                    "br.com.discstrike..", "java.lang..", "java.util..", "java.time..", "java.math..", "java.text..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule domainDoesNotKnowOuterLayers = noClasses()
            .that().resideInAPackage("br.com.discstrike.*.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "br.com.discstrike.*.application..", "br.com.discstrike.*.infrastructure..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule applicationDoesNotKnowAdapters = noClasses()
            .that().resideInAPackage("br.com.discstrike.*.application..")
            .should().dependOnClassesThat().resideInAPackage("br.com.discstrike.*.infrastructure..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule modulesHaveNoCycles = slices()
            .matching("br.com.discstrike.(*)..")
            .should().beFreeOfCycles();

    @ArchTest
    static final ArchRule usesConstructorInjection = NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

    @ArchTest
    static final ArchRule doesNotPrint = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
}
