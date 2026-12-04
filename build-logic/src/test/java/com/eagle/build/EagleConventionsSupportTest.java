package com.eagle.build;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("EagleConventionsSupport")
class EagleConventionsSupportTest {

    @Test
    @DisplayName("从打包资源读取版本号与 Checkstyle 规则文本")
    void readsBundledMetadataAndCheckstyle() {
        String eagleVersion = EagleConventionsSupport.eagleVersion();
        assertTrue(eagleVersion != null && !eagleVersion.isBlank());
        assertEquals("14.5.0", EagleConventionsSupport.version("checkstyle"));
        assertTrue(EagleConventionsSupport.checkstyleXml().contains("interfaceJavadoc"));
        assertThrows(IllegalStateException.class, () -> EagleConventionsSupport.version("nonExistentKey"));
    }

    @Test
    @DisplayName("独立外部项目解析为已发布 BOM Maven 坐标")
    void resolvesExternalBomCoordinate() {
        Project external = ProjectBuilder.builder().withName("external-service").build();
        Object bom = EagleConventionsSupport.resolveBomDependency(external);
        assertEquals("com.eagle:eagle-bom:" + EagleConventionsSupport.eagleVersion(), bom);
    }

    @Test
    @DisplayName("外部服务采用默认覆盖率基线 0.50，已登记模块沿用台账基线")
    void resolvesDefaultAndRecordedInstructionCoverage() {
        assertEquals(new BigDecimal("0.50"), EagleConventionsSupport.defaultInstructionCoverage("external-order-service"));
        assertEquals(new BigDecimal("0.65"), EagleConventionsSupport.defaultInstructionCoverage("eagle-auth-service"));
    }

    @Test
    @DisplayName("TestKit 实测外部项目应用 eagle.java-conventions 时生效 eagleCoverage 与领域分支门禁")
    void appliesEagleCoverageExtensionViaGradleRunner(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("settings.gradle"), "rootProject.name = 'external-order-service'\n");
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'eagle.java-conventions'
                }
                eagleCoverage {
                    minimumInstructionCoverage = 0.72
                }
                tasks.register('printCoverageRules') {
                    doLast {
                        def verify = tasks.named('jacocoTestCoverageVerification').get()
                        verify.violationRules.rules.each { r ->
                            r.limits.each { l ->
                                println("RULE:${r.element}:${l.counter}:${l.minimum}")
                            }
                        }
                    }
                }
                """);

        BuildResult result = GradleRunner.create()
                .withProjectDir(tempDir.toFile())
                .withPluginClasspath()
                .withArguments("printCoverageRules")
                .build();

        assertTrue(result.getOutput().contains("RULE:BUNDLE:INSTRUCTION:0.72"), result.getOutput());
        assertTrue(result.getOutput().contains("RULE:PACKAGE:BRANCH:0.60"), result.getOutput());
    }
}
