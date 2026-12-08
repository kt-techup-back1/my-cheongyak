package kr.co.mycheongyak;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ArchitectureTest {
    private static final String ROOT = "kr.co.mycheongyak";
    private static final String[] DOMAINS = {"housing", "member", "eligibility", "integration"};
    private static final com.tngtech.archunit.core.domain.JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(ROOT);

    @Test
    void applicationHasNoWebDependency() {
        noClasses().that().resideInAPackage("..application..").should().dependOnClassesThat()
                .resideInAnyPackage("..web..", "jakarta.servlet..", "org.springframework.web..")
                .check(CLASSES);
    }

    @Test
    void webAndOtherDomainsDoNotReachIntoPersistence() {
        noClasses().that().resideInAPackage("..web..").should().dependOnClassesThat()
                .resideInAPackage("..persistence..").check(CLASSES);
        for (String owner : DOMAINS) {
            noClasses().that().resideOutsideOfPackage(ROOT + "." + owner + "..").should().dependOnClassesThat()
                    .resideInAPackage(ROOT + "." + owner + "..persistence..")
                    .allowEmptyShould(true)
                    .check(CLASSES);
        }
    }

    @Test
    void topLevelPackagesDoNotFormCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(CLASSES);
    }
}
