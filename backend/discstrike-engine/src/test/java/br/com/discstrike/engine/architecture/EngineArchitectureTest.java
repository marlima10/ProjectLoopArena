package br.com.discstrike.engine.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeTests;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "br.com.discstrike.engine", importOptions = DoNotIncludeTests.class)
class EngineArchitectureTest {

    @ArchTest
    static final ArchRule usesOnlyPlainJava = noClasses()
            .should().dependOnClassesThat().resideOutsideOfPackages(
                    "br.com.discstrike.engine..", "java.lang..", "java.util..")
            .because("o motor não depende de framework, banco, rede, arquivos nem do pacote java.time");

    @ArchTest
    static final ArchRule doesNotReadTheClock = noClasses()
            .should().callMethod(System.class, "currentTimeMillis")
            .orShould().callMethod(System.class, "nanoTime")
            .orShould().callConstructor(java.util.Date.class)
            .orShould().callMethod(Math.class, "random")
            .orShould().dependOnClassesThat().belongToAnyOf(java.util.Random.class)
            .because("o mesmo lançamento precisa dar sempre o mesmo resultado");

    @ArchTest
    static final ArchRule packagesPointInward = layeredArchitecture()
            .consideringOnlyDependenciesInLayers()
            .layer("match").definedBy("..engine.match..")
            .layer("physics").definedBy("..engine.physics..")
            .layer("rules").definedBy("..engine.rules..")
            .layer("geometry").definedBy("..engine.geometry..")
            .layer("model").definedBy("..engine.model..")
            .whereLayer("match").mayNotBeAccessedByAnyLayer()
            .whereLayer("physics").mayOnlyBeAccessedByLayers("match")
            .whereLayer("rules").mayOnlyBeAccessedByLayers("match")
            .whereLayer("geometry").mayOnlyBeAccessedByLayers("match", "physics", "rules")
            .whereLayer("model").mayOnlyBeAccessedByLayers("match", "physics", "rules", "geometry");

    @ArchTest
    static final ArchRule doesNotPrint = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
}
