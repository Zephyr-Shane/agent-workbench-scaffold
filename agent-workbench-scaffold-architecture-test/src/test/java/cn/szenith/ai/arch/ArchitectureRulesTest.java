package cn.szenith.ai.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 架构规则自检 + 目标规则占位。
 *
 * <p>P0 只验证 ArchUnit 能工作；真正的模块规则随阶段逐步启用。</p>
 */
class ArchitectureRulesTest {

    /**
     * P0 Gate：故意违规必须被捕获。
     */
    @Test
    void archUnitDetectsIntentionalViolation() {
        JavaClasses classes = new ClassFileImporter()
                .importPackages("cn.szenith.ai.arch.fixture");

        ArchRule rule = classes()
                .that().resideInAPackage("..fixture.good..")
                .should().onlyDependOnClassesThat()
                .resideOutsideOfPackage("..fixture.bad..");

        AssertionError error = assertThrows(AssertionError.class, () -> rule.check(classes));
        assertTrue(error.getMessage().contains("BadService"),
                "错误信息应指出违规依赖，实际为：" + error.getMessage());
    }

    /**
     * INV-01：平台内核不得依赖 ADK。
     * 当前 domain 仍有 15 个文件依赖 ADK，P5 完成迁移后启用。
     */
    @Disabled("P5: domain 去 ADK 化完成后启用")
    @Test
    void domainMustNotDependOnAdk() {
        JavaClasses classes = new ClassFileImporter().importPackages("cn.szenith.ai.domain");

        ArchRule rule = classes()
                .that().resideInAPackage("cn.szenith.ai.domain..")
                .should().onlyDependOnClassesThat()
                .resideOutsideOfPackage("com.google.adk..");

        rule.check(classes);
    }

    /**
     * trigger 不得直接依赖 infrastructure 的 DAO 实现。
     * 当前两个 Controller 直接用了 DAO，P3 拆分后启用。
     */
    @Disabled("P3: Controller 拆分、DAO 下沉到 domain service 后启用")
    @Test
    void triggerMustNotDependOnInfrastructure() {
        JavaClasses classes = new ClassFileImporter().importPackages("cn.szenith.ai.trigger");

        ArchRule rule = classes()
                .that().resideInAPackage("cn.szenith.ai.trigger..")
                .should().onlyDependOnClassesThat()
                .resideOutsideOfPackage("cn.szenith.ai.infrastructure..");

        rule.check(classes);
    }
}
