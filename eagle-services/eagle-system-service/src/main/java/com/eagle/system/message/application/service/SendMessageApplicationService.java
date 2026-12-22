package com.eagle.system.message.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.system.message.domain.model.MessageCategory;
import com.eagle.system.message.domain.model.UserMessage;
import com.eagle.system.message.domain.repository.UserMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 站内消息发送应用服务。
 *
 * <p><strong>仅供本模块内部 Consumer 调用</strong>——其他业务模块/服务发送消息
 * 必须通过发布 {@code SendUserMessageIntegrationEvent} 集成事件触达，不要
 * 直接注入本服务（会引入跨模块耦合，违背模块拆分就绪原则）。
 *
 * @author sunshixiong
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SendMessageApplicationService {

    private final UserMessageRepository userMessageRepository;
    private final MessageWriteGuard writes;

    /**
     * 落库一条新消息。
     *
     * <p>带 bizKey 时按 bizKey 幂等去重；无 bizKey 时直接写入（调用方自行保证幂等，例如以 eventId 去重）。
     *
     * @return 新写入的消息，完全相同的重投返回 {@code null}
     * @throws DeliveryConflict 业务键已被其他投递意图使用
     */
    @Transactional
    @Nullable
    public UserMessage send(Long userId, MessageCategory category, String title,
                            String content, @Nullable String bizKey) {
        writes.requireWritable();
        if (bizKey != null && !bizKey.isBlank()) {
            String tenant = TenantContextHolder.getTenantId();
            userMessageRepository.lockDelivery(tenant == null ? "" : tenant, bizKey);
            var first = userMessageRepository.findByBizKey(bizKey);
            if (first.isPresent()) {
                if (!first.get().matchesDelivery(userId, category, title, content)) {
                    throw new DeliveryConflict();
                }
                log.info("重复站内信已跳过");
                return null;
            }
        }
        UserMessage m = UserMessage.create(userId, category, title, content,
                bizKey == null || bizKey.isBlank() ? null : bizKey);
        UserMessage saved = userMessageRepository.save(m);
        log.info("站内信已写入 category={}", category);
        return saved;
    }

    /** 禁止在异常中携带业务键或任何消息字段。 */
    public static final class DeliveryConflict extends RuntimeException {
        private DeliveryConflict() {
            super("站内信业务键与原投递意图冲突");
        }
    }
}
