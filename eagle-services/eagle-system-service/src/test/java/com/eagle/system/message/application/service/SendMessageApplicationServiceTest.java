package com.eagle.system.message.application.service;

import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.system.message.domain.model.MessageCategory;
import com.eagle.system.message.domain.model.UserMessage;
import com.eagle.system.message.domain.repository.UserMessageRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SendMessageApplicationService")
class SendMessageApplicationServiceTest {

    private static final Long USER_ID = 100L;

    @Mock
    private UserMessageRepository userMessageRepository;

    @Mock
    private MessageWriteGuard writes;

    @InjectMocks
    private SendMessageApplicationService service;

    @Nested
    @DisplayName("send")
    class Send {

        @Test
        @DisplayName("无 bizKey：直接落库")
        void shouldSaveWithoutBizKey() {
            when(userMessageRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            UserMessage saved = service.send(USER_ID, MessageCategory.SYSTEM, "t", "c", null);

            assertThat(saved).isNotNull();
            assertThat(saved.getUserId()).isEqualTo(USER_ID);
            assertThat(saved.isRead()).isFalse();
            verify(userMessageRepository, never()).findByBizKey(any());
        }

        @Test
        @DisplayName("有 bizKey 且未存在：落库")
        void shouldSaveWhenBizKeyNew() {
            when(userMessageRepository.findByBizKey("bk-1")).thenReturn(Optional.empty());
            when(userMessageRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            UserMessage saved = service.send(USER_ID, MessageCategory.TRADE, "t", "c", "bk-1");

            assertThat(saved).isNotNull();
            assertThat(saved.getBizKey()).isEqualTo("bk-1");
        }

        @Test
        @DisplayName("有 bizKey 且已存在：跳过，返回 null")
        void shouldSkipWhenBizKeyExists() {
            var first = UserMessage.create(USER_ID, MessageCategory.TRADE, "t", "c", "bk-1");
            first.markRead();
            when(userMessageRepository.findByBizKey("bk-1")).thenReturn(Optional.of(first));

            UserMessage saved = service.send(USER_ID, MessageCategory.TRADE, "t", "c", "bk-1");

            assertThat(saved).isNull();
            verify(userMessageRepository, never()).save(any());
        }

        @Test
        @DisplayName("同一键改变接收人、分类、标题或正文都必须拒绝且不暴露内容")
        void shouldRejectChangedIntentWhenKeyIsReused() {
            var first = UserMessage.create(USER_ID, MessageCategory.TRADE, "title", "content", "key");
            when(userMessageRepository.findByBizKey("key")).thenReturn(Optional.of(first));
            com.eagle.common.tenant.TenantContextHolder.runAsTenant("blue", () -> {
                for (int i = 0; i < 4; i++) {
                    int field = i;
                    assertThatThrownBy(() -> service.send(field == 0 ? 101L : USER_ID,
                            field == 1 ? MessageCategory.SYSTEM : MessageCategory.TRADE,
                            field == 2 ? "changed" : "title", field == 3 ? "changed" : "content", "key"))
                            .isInstanceOf(SendMessageApplicationService.DeliveryConflict.class)
                            .hasMessage("站内信业务键与原投递意图冲突");
                }
            });
            var order = org.mockito.Mockito.inOrder(userMessageRepository);
            order.verify(userMessageRepository).lockDelivery("blue", "key");
            order.verify(userMessageRepository).findByBizKey("key");
            verify(userMessageRepository, never()).save(any());
        }

        @Test
        @DisplayName("空白 bizKey 视同无 bizKey：直接落库")
        void shouldTreatBlankBizKeyAsAbsent() {
            when(userMessageRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            service.send(USER_ID, MessageCategory.SYSTEM, "t", "c", "   ");

            verify(userMessageRepository, never()).findByBizKey(any());
        }
    }
}
