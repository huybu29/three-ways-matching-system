package com.tmw.backend.architecture;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ModuleBoundaryTest {

    private static final Logger log = LoggerFactory.getLogger(ModuleBoundaryTest.class);
    private static final String BASE_PACKAGE = "com.tmw.backend";
    private static final boolean ENFORCE_STRICT_BOUNDARIES = true;

    private static final List<String> BUSINESS_MODULES = List.of(
            "identity",
            "masterdata",
            "purchaseorder",
            "goodsreceipt",
            "invoice",
            "allocation",
            "matching",
            "approval",
            "posting",
            "matchexception",
            "audit",
            "report"
    );

    private static JavaClasses importedClasses;

    @BeforeAll
    static void setUp() {
        importedClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(BASE_PACKAGE);
    }

    @Test
    @DisplayName("Các module nghiệp vụ chỉ được giao tiếp chéo qua gói api hoặc common")
    void businessModulesMustOnlyAccessOtherModulesViaApiPackage() {
        for (String sourceModule : BUSINESS_MODULES) {
            String sourcePackage = BASE_PACKAGE + "." + sourceModule + "..";

            for (String targetModule : BUSINESS_MODULES) {
                if (sourceModule.equals(targetModule)) {
                    continue;
                }

                ArchRule boundaryRule = noClasses()
                        .that().resideInAPackage(sourcePackage)
                        .should().dependOnClassesThat()
                        .resideInAnyPackage(
                                BASE_PACKAGE + "." + targetModule + ".entity..",
                                BASE_PACKAGE + "." + targetModule + ".repository..",
                                BASE_PACKAGE + "." + targetModule + ".service..",
                                BASE_PACKAGE + "." + targetModule + ".controller..",
                                BASE_PACKAGE + "." + targetModule + ".mapper..",
                                BASE_PACKAGE + "." + targetModule + ".dto..",
                                BASE_PACKAGE + "." + targetModule + ".domain..",
                                BASE_PACKAGE + "." + targetModule + ".security..",
                                BASE_PACKAGE + "." + targetModule + ".aop.."
                        )
                        .because(String.format(
                                "Module '%s' chỉ được truy cập module '%s' thông qua gói '%s.%s.api'",
                                sourceModule, targetModule, BASE_PACKAGE, targetModule
                        ));

                evaluateRule(boundaryRule);
            }
        }
    }

    @Test
    @DisplayName("Gói common không được phụ thuộc ngược vào các module nghiệp vụ")
    void commonPackageMustNotDependOnBusinessModules() {
        String[] businessPackages = BUSINESS_MODULES.stream()
                .map(m -> BASE_PACKAGE + "." + m + "..")
                .toArray(String[]::new);

        ArchRule commonRule = noClasses()
                .that().resideInAPackage(BASE_PACKAGE + ".common..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(businessPackages);

        evaluateRule(commonRule);
    }

    private void evaluateRule(ArchRule rule) {
        if (ENFORCE_STRICT_BOUNDARIES) {
            rule.check(importedClasses);
            return;
        }
        EvaluationResult result = rule.evaluate(importedClasses);
        if (result.hasViolation()) {
            result.getFailureReport().getDetails().forEach(detail ->
                    log.warn("[ARCHUNIT-WARNING] {}", detail)
            );
        }
    }
}