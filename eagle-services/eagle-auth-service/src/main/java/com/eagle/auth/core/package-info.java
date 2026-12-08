/**
 * 认证授权核心域（Auth Bounded Context）。
 *
 * <p><strong>职责</strong>：用户身份认证、OAuth2 授权服务器、微信/Apple/短信登录、
 * 账号生命周期管理、JWT 签发与黑名单。
 *
 * <p><strong>内部分层</strong>（DDD，方向：interfaces → application → domain ← infrastructure）：
 * <ul>
 *   <li>{@code core.interfaces}     — REST Controller 与 DTO</li>
 *   <li>{@code core.application}    — 应用服务（用例编排、事务边界）</li>
 *   <li>{@code core.domain}         — 聚合根 / 值对象 / 领域事件 / Driven Port</li>
 *   <li>{@code core.infrastructure} — JPA、远程客户端、安全适配器、事件处理器</li>
 * </ul>
 * 另有 {@code core.config} 与四层平级，存放 {@code @ConfigurationProperties} 配置契约：
 * 配置是应用输入而非基础设施实现，各层都可直接读取。
 *
 * <p><strong>对外契约</strong>：
 * <ul>
 *   <li>{@code auth.core::event} — 领域事件定义包（Outbox 外发转集成事件）</li>
 * </ul>
 *
 * <p><strong>跨服务集成</strong>（auth-service 已拆分为独立服务）：
 * <ul>
 *   <li>RabbitMQ exchange {@code eagle_auth_events} 发布账号与登录集成事件（Outbox 可靠投递）</li>
 *   <li>暴露 {@code /internal/accounts/**}、{@code /internal/online-users/**} 与 {@code /internal/account-blacklist/**} 内部端点</li>
 *   <li>调用 system-service 的 {@code /internal/authorization/{accountId}} 构造 JWT claims</li>
 * </ul>
 *
 * <p><strong>依赖约束</strong>：{@code allowedDependencies = {}} 表示本模块不依赖任何
 * 业务模块（仅隐式依赖 {@code common} 共享内核）。
 *
 * @author sunshixiong
 */
@ApplicationModule(
        displayName = "认证授权核心域",
        allowedDependencies = {}
)
package com.eagle.auth.core;

import org.springframework.modulith.ApplicationModule;
