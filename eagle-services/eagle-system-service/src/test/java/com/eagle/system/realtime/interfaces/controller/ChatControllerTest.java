package com.eagle.system.realtime.interfaces.controller;

import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.codes.OperationErrorCode;
import com.eagle.system.realtime.domain.port.ChatPushPort;
import com.eagle.system.realtime.interfaces.dto.ChatMessage;
import com.eagle.system.realtime.interfaces.dto.PrivateMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("ChatController")
class ChatControllerTest {

    @Mock
    private ChatPushPort chatPushPort;

    @InjectMocks
    private ChatController controller;

    @Test
    @DisplayName("广播与私信校验通过后直接委托 ChatPushPort")
    void shouldDelegateValidatedMessagesToChatPushPort() {
        ChatMessage publicMsg = new ChatMessage("hello", "alice");
        PrivateMessage privateMsg = new PrivateMessage("bob", "hi", "alice");

        controller.sendMessage(publicMsg, () -> "alice");
        controller.sendPrivateMessage(privateMsg, () -> "alice");

        verify(chatPushPort).broadcastPublic(publicMsg);
        verify(chatPushPort).sendPrivate("bob", privateMsg);
    }

    @Test
    @DisplayName("消息内容或收件人缺失应抛出对应 DomainException")
    void shouldRejectBlankContentOrRecipient() {
        assertThatThrownBy(() -> controller.sendMessage(new ChatMessage(" ", "alice"), null))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(OperationErrorCode.MESSAGE_REQUIRED);

        assertThatThrownBy(() -> controller.sendPrivateMessage(new PrivateMessage(" ", "hi", "alice"), null))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(OperationErrorCode.RECIPIENT_REQUIRED);

        assertThatThrownBy(() -> controller.sendPrivateMessage(new PrivateMessage("bob", "", "alice"), null))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(OperationErrorCode.MESSAGE_REQUIRED);

        verifyNoInteractions(chatPushPort);
    }
}
