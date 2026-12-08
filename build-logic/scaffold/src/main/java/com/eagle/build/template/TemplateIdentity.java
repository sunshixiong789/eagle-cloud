package com.eagle.build.template;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 整仓项目模板转换所用的多形态项目标识模型。
 *
 * @param brand       单段小写品牌短标识（如 {@code nova}）
 * @param group       Maven Group 与 Java 根包名（如 {@code io.acme.nova}）
 * @param repoName    仓库与根工程名（如 {@code nova-cloud}）
 * @param displayName 文档与启动横幅展示名（如 {@code Nova Cloud}）
 * @param domain      主域名（如 {@code nova.io}）
 * @param cloudDomain Kubernetes 标签/注解使用的云域名（默认与 {@code domain} 一致）
 */
public record TemplateIdentity(
        String brand,
        String group,
        String repoName,
        String displayName,
        String domain,
        String cloudDomain
) {

    private static final Pattern BRAND_PATTERN = Pattern.compile("^[a-z][a-z0-9]{1,20}$");
    private static final Pattern GROUP_PATTERN = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");
    private static final Pattern REPO_NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,40}$");
    private static final Pattern DOMAIN_PATTERN = Pattern.compile("^[a-z0-9-]+(\\.[a-z0-9-]+)+$");

    public TemplateIdentity {
        if (brand == null || !BRAND_PATTERN.matcher(brand).matches()) {
            throw new IllegalArgumentException(
                    "brand 不合法（需为小写字母开头的 2..21 位字母数字，匹配 ^[a-z][a-z0-9]{1,20}$）: " + brand);
        }
        if (group == null || !GROUP_PATTERN.matcher(group).matches()) {
            throw new IllegalArgumentException(
                    "group 不合法（至少两段合法 Java 包名）: " + group);
        }
        if (repoName == null || !REPO_NAME_PATTERN.matcher(repoName).matches()) {
            throw new IllegalArgumentException(
                    "repoName 不合法（需匹配 ^[a-z][a-z0-9-]{1,40}$）: " + repoName);
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName 不能为空");
        }
        if (domain == null || !DOMAIN_PATTERN.matcher(domain).matches()) {
            throw new IllegalArgumentException("domain 不合法: " + domain);
        }
        if (cloudDomain == null || !DOMAIN_PATTERN.matcher(cloudDomain).matches()) {
            throw new IllegalArgumentException("cloudDomain 不合法: " + cloudDomain);
        }
    }

    /**
     * 返回当前真源仓库的项目标识；随仓库导出后会自动演进为新项目的源标识。
     *
     * @return 当前仓库标识
     */
    public static TemplateIdentity currentRepo() {
        return new TemplateIdentity(
                "eagle",
                "com.eagle",
                "eagle-cloud",
                "Eagle Cloud",
                "eagle.com",
                "eagle.cloud"
        );
    }

    /**
     * 基于必填 {@code brand} 与可选覆写参数推导完整目标标识。
     *
     * @param brand       必填短标识
     * @param groupOpt    可选 Maven group / 根包名
     * @param repoNameOpt 可选仓库名
     * @param displayOpt  可选展示名
     * @param domainOpt   可选主域名
     * @return 校验后的目标标识
     */
    public static TemplateIdentity derive(
            String brand,
            String groupOpt,
            String repoNameOpt,
            String displayOpt,
            String domainOpt
    ) {
        if (brand == null || !BRAND_PATTERN.matcher(brand.trim()).matches()) {
            throw new IllegalArgumentException(
                    "brand 不合法（需为小写字母开头的 2..21 位字母数字，匹配 ^[a-z][a-z0-9]{1,20}$）: " + brand);
        }
        String normalizedBrand = brand.trim();
        String pascal = Character.toUpperCase(normalizedBrand.charAt(0)) + normalizedBrand.substring(1);

        String resolvedGroup = hasText(groupOpt) ? groupOpt.trim() : "com." + normalizedBrand;
        String resolvedRepoName = hasText(repoNameOpt) ? repoNameOpt.trim() : normalizedBrand + "-cloud";
        String resolvedDisplayName = hasText(displayOpt) ? displayOpt.trim() : pascal + " Cloud";
        String resolvedDomain = hasText(domainOpt) ? domainOpt.trim() : normalizedBrand + ".com";

        return new TemplateIdentity(
                normalizedBrand,
                resolvedGroup,
                resolvedRepoName,
                resolvedDisplayName,
                resolvedDomain,
                resolvedDomain
        );
    }

    /**
     * 首字母大写的驼峰标识（如 {@code Nova}）。
     *
     * @return PascalCase 品牌名
     */
    public String pascalBrand() {
        return Character.toUpperCase(brand.charAt(0)) + brand.substring(1);
    }

    /**
     * 全大写标识，用于环境变量与常量前缀（如 {@code NOVA}）。
     *
     * @return UPPERCASE 品牌名
     */
    public String upperBrand() {
        return brand.toUpperCase(Locale.ROOT);
    }

    /**
     * 斜杠分隔的包路径（如 {@code io/acme/nova}）。
     *
     * @return 包路径
     */
    public String groupPath() {
        return group.replace('.', '/');
    }

    /**
     * Java 字符串字面量中的双反斜杠正则包名（如 {@code io\\.acme\\.nova}）。
     *
     * @return Java 正则转义包名
     */
    public String javaRegexEscapedGroup() {
        return group.replace(".", "\\\\.");
    }

    /**
     * 正则表达式中的单反斜杠转义包名（如 {@code io\.acme\.nova}）。
     *
     * @return 正则转义包名
     */
    public String singleRegexEscapedGroup() {
        return group.replace(".", "\\.");
    }

    /**
     * Checkstyle {@code SuppressionXpathSingleFilter} 中的路径匹配正则（如 {@code [\\/]io[\\/]acme[\\/]nova[\\/]}）。
     *
     * @return Checkstyle 文件路径正则
     */
    public String checkstylePathRegex() {
        return "[\\\\/]" + String.join("[\\\\/]", group.split("\\.")) + "[\\\\/]";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
