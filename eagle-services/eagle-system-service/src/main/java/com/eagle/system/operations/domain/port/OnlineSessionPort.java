package com.eagle.system.operations.domain.port;

import java.util.List;

public interface OnlineSessionPort {

    List<OnlineUserSnapshot> listOnlineUsers();

    void forceLogout(String tokenId);
}
