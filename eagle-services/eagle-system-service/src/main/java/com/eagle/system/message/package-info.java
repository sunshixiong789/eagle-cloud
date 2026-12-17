/**
 * 站内消息模块（Message Bounded Context）。
 *
 * <p><strong>定位</strong>：平台级横切能力——通用站内消息中心。任何业务方需要给用户发站内信，
 * 通过发布 {@link com.eagle.amqp.events.SendUserMessageIntegrationEvent}
 * 到 {@link com.eagle.amqp.events.CommonMessageTopics#USER_MESSAGE_SEND}
 * 即可，本模块统一消费、落库、推送。
 *
 * <p><strong>职责</strong>：
 * <ul>
 *   <li>消费 {@code SendUserMessageIntegrationEvent}，落库 {@code user_message} 表</li>
 *   <li>提供用户侧 REST：消息列表、未读数、标记已读</li>
 *   <li>消息落库后通过 WebSocket 推送给在线用户</li>
 * </ul>
 *
 * <p><strong>解耦原则（拆分就绪）</strong>：
 * <ul>
 *   <li>通过 {@code tenant::query} 校验写入期间目标租户的状态</li>
 *   <li>不订阅任何业务集成事件，仅订阅唯一通用 topic {@code user_message_send}</li>
 *   <li>仅向外发布领域事件（{@code message::event}、{@code message::announcement-event}），由实时推送模块异步订阅，不反向耦合推送通道</li>
 *   <li>{@code user_message} 表不与任何其他表 JOIN，仅含 {@code user_id} 字段</li>
 * </ul>
 *
 * @author sunshixiong
 */
@ApplicationModule(displayName = "站内消息模块", allowedDependencies = {"tenant::query"})
package com.eagle.system.message;

import org.springframework.modulith.ApplicationModule;
