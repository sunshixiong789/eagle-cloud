package com.eagle.system.realtime.domain.port;

public interface ChatPushPort {

    void sendToUser(String userId, String destination, Object payload);

    void broadcast(String destination, Object payload);
}
