package com.eagle.build.template;

import java.nio.file.Path;
import java.util.Locale;

/**
 * 整仓项目模板导出任务规格。
 *
 * @param source    源仓库标识
 * @param target    目标项目标识
 * @param targetDir 目标输出目录
 * @param force     是否允许清空并覆盖已有非空目标目录
 * @param initGit   是否在导出完成后初始化 Git 仓库
 */
public record ProjectTemplateSpec(
        TemplateIdentity source,
        TemplateIdentity target,
        Path targetDir,
        boolean force,
        boolean initGit
) {

    public ProjectTemplateSpec {
        if (source == null) {
            throw new IllegalArgumentException("source 不能为空");
        }
        if (target == null) {
            throw new IllegalArgumentException("target 不能为空");
        }
        if (targetDir == null) {
            throw new IllegalArgumentException("targetDir 不能为空");
        }
        if (source.brand().equals(target.brand())) {
            throw new IllegalArgumentException("目标 brand 不能与源标识相同: " + target.brand());
        }
        if (source.group().equals(target.group())) {
            throw new IllegalArgumentException("目标 group 不能与源标识相同: " + target.group());
        }
        String srcBrand = source.brand().toLowerCase(Locale.ROOT);
        if (target.brand().toLowerCase(Locale.ROOT).contains(srcBrand)
                || target.group().toLowerCase(Locale.ROOT).contains(srcBrand)
                || target.repoName().toLowerCase(Locale.ROOT).contains(srcBrand)
                || target.displayName().toLowerCase(Locale.ROOT).contains(srcBrand)
                || target.domain().toLowerCase(Locale.ROOT).contains(srcBrand)
                || target.cloudDomain().toLowerCase(Locale.ROOT).contains(srcBrand)) {
            throw new IllegalArgumentException(
                    "目标标识字段不得包含源标识子串 '" + source.brand() + "'，否则无法做零残留审计");
        }
    }
}
