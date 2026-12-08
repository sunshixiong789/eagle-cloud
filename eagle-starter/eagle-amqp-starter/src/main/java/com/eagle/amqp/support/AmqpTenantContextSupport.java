package com.eagle.amqp.support;

import com.eagle.common.event.BaseEvent;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import org.jspecify.annotations.Nullable;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

/**
 * AMQP 消息发布与消费阶段的多租户上下文传播辅助工具。
 */
public final class AmqpTenantContextSupport {

    private AmqpTenantContextSupport() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 构造 JSON 载荷的标准 {@link MessageProperties}，并在多租户开启时写入租户请求头。
     *
     * @param event 待发布领域事件
     * @return 已填充基础元信息及租户头的 {@link MessageProperties}
     */
    public static MessageProperties createJsonMessageProperties(BaseEvent event) {
        MessageProperties messageProperties = new MessageProperties();
        messageProperties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        messageProperties.setContentEncoding("UTF-8");
        messageProperties.setMessageId(event.getEventId());
        messageProperties.setCorrelationId(event.getEventId());
        applyTenantHeader(messageProperties, event);
        return messageProperties;
    }

    /**
     * 在多租户开启时将合法租户标识写入 AMQP {@link MessageProperties} 头。
     *
     * <p>优先采用 {@link BaseEvent#getTenantId()}；若事件未携带，则在当前线程未处于忽略租户作用域时
     * 回落读取 {@link TenantContextHolder#getTenantId()}，并通过 {@link TenantIdValidator#isValid(String)}
     * 校验后写入 {@link TenantRuntime#getHeaderName()}。
     *
     * @param messageProperties AMQP 消息属性
     * @param event             待发布领域事件
     */
    public static void applyTenantHeader(MessageProperties messageProperties, BaseEvent event) {
        if (!TenantRuntime.isEnabled()) {
            return;
        }
        String tenantId = normalizeBlankToNull(event.getTenantId());
        if (tenantId == null && !TenantContextHolder.isIgnoreTenant()) {
            tenantId = normalizeBlankToNull(TenantContextHolder.getTenantId());
        }
        if (tenantId != null && TenantIdValidator.isValid(tenantId)) {
            messageProperties.setHeader(TenantRuntime.getHeaderName(), tenantId);
        }
    }

    /**
     * 消费阶段解析并校验消息归属租户 ID。
     *
     * <p>仅在多租户开启时生效：优先读取事件体中的 {@code tenantId}，缺失或空白时回落读取 AMQP Header
     * {@link TenantRuntime#getHeaderName()}，并经 {@link TenantIdValidator#validateNullable(String)} 严格校验。
     * 若均未携带租户标识则返回 {@code null}（表示全局事件）。
     *
     * @param event   反序列化后的领域事件
     * @param message 原始 AMQP 消息
     * @return 校验通过的租户 ID，全局事件或未开启多租户时返回 {@code null}
     */
    public static @Nullable String resolveTenantId(BaseEvent event, Message message) {
        if (!TenantRuntime.isEnabled()) {
            return null;
        }
        String candidate = normalizeBlankToNull(event.getTenantId());
        if (candidate == null) {
            Object header = message.getMessageProperties().getHeaders().get(TenantRuntime.getHeaderName());
            candidate = header != null ? normalizeBlankToNull(header.toString()) : null;
        }
        return TenantIdValidator.validateNullable(candidate);
    }

    private static @Nullable String normalizeBlankToNull(@Nullable String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}
