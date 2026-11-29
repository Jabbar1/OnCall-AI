package com.qcs.oncall.app;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ArchitectureTest {
    @Test void packagesHaveNoCyclesAndOnlyCompositionDependsOnImplementations() {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests()).importPackages("com.qcs.oncall");
        noClasses().that().resideInAnyPackage("com.qcs.oncall.api..", "com.qcs.oncall.core..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "liquibase..", "java.sql..", "javax.sql..")
                .check(classes);
        slices().matching("com.qcs.oncall.(*)..").should().beFreeOfCycles().check(classes);
        for (String boundary : new String[]{"api", "core", "connectors", "ai"}) {
            noClasses().that().resideInAPackage("com.qcs.oncall." + boundary + "..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            java.util.Arrays.stream(new String[]{"core", "connectors", "ai", "app"})
                                    .filter(other -> !other.equals(boundary))
                                    .map(other -> "com.qcs.oncall." + other + "..").toArray(String[]::new))
                    .allowEmptyShould(true).check(classes);
        }
    }
}
