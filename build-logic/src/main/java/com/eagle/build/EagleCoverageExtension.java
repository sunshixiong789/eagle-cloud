package com.eagle.build;

import org.gradle.api.provider.Property;

import java.math.BigDecimal;

/**
 * JaCoCo 覆盖率门禁扩展（{@code eagleCoverage}）。
 *
 * <p>允许外部独立业务服务覆盖默认指令覆盖率与领域模型分支覆盖率门槛，
 * 未显式配置时默认启用通用门槛（指令 ≥ 0.50，{@code *.domain.model} 分支 ≥ 0.60）。
 */
public abstract class EagleCoverageExtension {

    /**
     * 是否启用 {@code jacocoTestCoverageVerification} 校验，默认 {@code true}。
     */
    public abstract Property<Boolean> getEnabled();

    /**
     * 模块整体指令覆盖率下限（0..1）；设为 {@code 0} 时跳过整体指令覆盖率规则。
     */
    public abstract Property<BigDecimal> getMinimumInstructionCoverage();

    /**
     * {@code *.domain.model} 包分支覆盖率下限（0..1）；设为 {@code 0} 时跳过领域分支规则。
     */
    public abstract Property<BigDecimal> getMinimumDomainBranchCoverage();
}
