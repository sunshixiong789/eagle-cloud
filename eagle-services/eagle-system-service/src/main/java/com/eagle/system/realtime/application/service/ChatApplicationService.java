package com.eagle.system.realtime.application.service;

import com.eagle.system.realtime.domain.port.ChatPushPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChatApplicationService {

    private final ChatPushPort pushPort;

    public void broadcast(Object message) {
        pushPort.broadcast("/topic/public", message);
    }

    public void sendPrivateMessage(String userId, Object message) {
        pushPort.sendToUser(userId, "/queue/private", message);
    }
}
