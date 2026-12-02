package com.eagle.system.base.infrastructure.adapter;

import com.eagle.system.base.infrastructure.remote.AuthClientFacade;
import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
class OnlineSessionAdapter implements OnlineSessionPort {

    private final AuthClientFacade authClient;

    @Override
    public List<OnlineUserSnapshot> listOnlineUsers() {
        return authClient.listOnlineUsers();
    }

    @Override
    public void forceLogout(String tokenId) {
        authClient.forceLogout(tokenId);
    }
}
