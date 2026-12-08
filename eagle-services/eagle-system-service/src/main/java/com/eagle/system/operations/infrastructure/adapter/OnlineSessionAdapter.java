package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.infrastructure.remote.AuthOnlineUserClient;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.util.List;

/**
 * {@link OnlineSessionPort} 远程适配器：封装 {@code eagle-auth-service} 在线会话查询熔断降级与强退透传。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)
@RequiredArgsConstructor
public class OnlineSessionAdapter implements OnlineSessionPort {

    private final AuthOnlineUserClient onlineUserClient;

    /**
     * 列出当前所有在线用户；下游不可达或熔断开路时降级为空列表。
     */
    @Override
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "listOnlineUsersFallback")
    public List<OnlineUserSnapshot> listOnlineUsers() {
        return onlineUserClient.listOnlineUsers();
    }

    /**
     * 强制下线指定 token。不走熔断/降级——这是写操作，必须由调用方感知失败。
     */
    @Override
    public void forceLogout(String tokenId) {
        onlineUserClient.forceLogout(tokenId);
    }

    @SuppressWarnings("unused")
    private List<OnlineUserSnapshot> listOnlineUsersFallback(Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        log.warn("listOnlineUsers 降级为空列表(可能熔断开路或下游故障)", ex);
        return List.of();
    }

    private static boolean isFallbackEligible(Throwable ex) {
        return ex instanceof RestClientException
                || ex instanceof CallNotPermittedException;
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(Throwable ex) throws E {
        throw (E) ex;
    }
}
