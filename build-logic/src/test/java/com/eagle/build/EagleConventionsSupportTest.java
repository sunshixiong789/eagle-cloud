package com.eagle.build;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
}
