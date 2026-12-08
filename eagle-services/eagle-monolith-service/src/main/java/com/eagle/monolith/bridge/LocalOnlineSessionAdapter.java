package com.eagle.monolith.bridge;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * {@link OnlineSessionPort} 的单体进程内直调适配器。
 */
@Component
@RequiredArgsConstructor
public class LocalOnlineSessionAdapter implements OnlineSessionPort {

    private final OnlineUserPort onlineUserPort;

    @Override
    public List<OnlineUserSnapshot> listOnlineUsers() {
        return onlineUserPort.listOnlineUsers().stream()
                .map(LocalOnlineSessionAdapter::toSnapshot)
                .toList();
    }

    @Override
    public void forceLogout(String tokenId) {
        onlineUserPort.forceLogout(tokenId);
    }

    private static OnlineUserSnapshot toSnapshot(OnlineUserInfo info) {
        return new OnlineUserSnapshot(
                info.tokenId(),
                info.userId(),
                info.username(),
                info.ip(),
                info.loginTime(),
                info.lastActiveTime(),
                info.browser(),
                info.os(),
                info.expiresIn());
    }
}
