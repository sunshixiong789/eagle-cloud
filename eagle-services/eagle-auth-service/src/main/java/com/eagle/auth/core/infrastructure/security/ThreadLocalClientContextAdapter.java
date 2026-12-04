package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.port.ClientContextPort;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 基于 {@link ClientIpHolder} 的请求客户端上下文适配器。
 *
 * @author sunshixiong
 */
@Component
public class ThreadLocalClientContextAdapter implements ClientContextPort {

    @Override
    public @Nullable String currentClientIp() {
        return ClientIpHolder.get();
    }
}
