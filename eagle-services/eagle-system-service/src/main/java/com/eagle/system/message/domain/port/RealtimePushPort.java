package com.eagle.system.message.domain.port;

public interface RealtimePushPort {

    void sendToUser(String userId, String destination, Object payload);

    void broadcastLocally(String destination, Object payload);
}
