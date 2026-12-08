package com.eagle.build.template;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("TemplateIdentity 与 ProjectTemplateSpec")
class TemplateIdentityTest {

    @Test
    @DisplayName("仅传 brand 时自动推导 group、repoName、displayName 与 domain")
    void derivesDefaultsFromBrandOnly() {
        TemplateIdentity id = TemplateIdentity.derive("nova", null, null, null, null);

        assertEquals("nova", id.brand());
        assertEquals("com.nova", id.group());
        assertEquals("nova-cloud", id.repoName());
        assertEquals("Nova Cloud", id.displayName());
        assertEquals("nova.com", id.domain());
        assertEquals("nova.com", id.cloudDomain());
        assertEquals("Nova", id.pascalBrand());
        assertEquals("NOVA", id.upperBrand());
        assertEquals("com/nova", id.groupPath());
    }

    @Test
    @DisplayName("支持显式覆写多级包名、仓库名、展示名与域名并正确生成正则转义")
    void supportsExplicitMultiSegmentOverridesAndEscapes() {
        TemplateIdentity id = TemplateIdentity.derive(
                "aurora",
                "io.acme.aurora",
                "aurora-pay-cloud",
                "Aurora Pay Cloud",
                "aurora.io"
        );

        assertEquals("io.acme.aurora", id.group());
        assertEquals("io/acme/aurora", id.groupPath());
        assertEquals("io\\\\.acme\\\\.aurora", id.javaRegexEscapedGroup());
        assertEquals("io\\.acme\\.aurora", id.singleRegexEscapedGroup());
        assertEquals("[\\\\/]io[\\\\/]acme[\\\\/]aurora[\\\\/]", id.checkstylePathRegex());
        assertEquals("aurora-pay-cloud", id.repoName());
        assertEquals("Aurora Pay Cloud", id.displayName());
        assertEquals("aurora.io", id.domain());
        assertEquals("aurora.io", id.cloudDomain());
    }

    @Test
    @DisplayName("拒绝非法 brand、单段 group、非法 repoName 或 domain")
    void rejectsInvalidIdentityFields() {
        assertThrows(IllegalArgumentException.class,
                () -> TemplateIdentity.derive("nova-pay", null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> TemplateIdentity.derive("1nova", null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> TemplateIdentity.derive("nova", "nova", null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> TemplateIdentity.derive("nova", null, "Nova_Cloud", null, null));
        assertThrows(IllegalArgumentException.class,
                () -> TemplateIdentity.derive("nova", null, null, null, "localhost"));
    }

    @Test
    @DisplayName("规格校验拒绝同品牌、同包名及包含源品牌子串的目标标识")
    void rejectsConflictingOrSubstringTargets() {
        TemplateIdentity src = new TemplateIdentity(
                "phoenix", "com.phoenix", "phoenix-cloud", "Phoenix Cloud", "phoenix.com", "phoenix.cloud");
        Path out = Path.of("build/out");

        assertThrows(IllegalArgumentException.class,
                () -> new ProjectTemplateSpec(src, src, out, false, false));

        TemplateIdentity sameGroup = TemplateIdentity.derive("aurora", "com.phoenix", null, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> new ProjectTemplateSpec(src, sameGroup, out, false, false));

        TemplateIdentity substringTarget = TemplateIdentity.derive("myphoenix", "com.acme", null, null, null);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new ProjectTemplateSpec(src, substringTarget, out, false, false));
        assertTrue(ex.getMessage().contains("phoenix"));
    }
}
