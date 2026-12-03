/**
 * auth 域的领域模型包（Named Interface "domain-model"）
 * <p>
 * 包含 auth 域的核心值对象，对 {@code system} 模块开放，
 * system 模块在实现出站端口时需要构造并返回这些类型。
 *
 * @author sunshixiong
 */
@NamedInterface("domain-model")
@NullMarked
package com.eagle.auth.core.domain.model;

import org.springframework.modulith.NamedInterface;
import org.jspecify.annotations.NullMarked;
