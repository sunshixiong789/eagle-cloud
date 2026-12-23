package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.common.exception.codes.CommonErrorCode;
import org.jspecify.annotations.Nullable;
import java.util.function.Supplier;
import com.eagle.system.operations.infrastructure.remote.AuthOnlineUserClient;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import com.eagle.resource.server.util.SecurityUtils;
import com.eagle.common.dto.ErrorResult;
import org.slf4j.MDC;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;


/**
 * {@link OnlineSessionPort} 远程适配器：封装 {@code eagle-auth-service} 在线会话查询熔断降级与强退透传。
 */
@Component
@RequiredArgsConstructor
public class OnlineSessionAdapter implements OnlineSessionPort {

    private final AuthOnlineUserClient onlineUserClient;

    @Override
    @CircuitBreaker(name = "eagle-default")
    public Page page(@Nullable String tenant, int page, int size) {
        return read(() -> onlineUserClient.page(tenant, page, size));
    }

    @Override
    @CircuitBreaker(name = "eagle-default")
    public long count(@Nullable String tenant) {
        return read(() -> onlineUserClient.count(tenant));
    }

    @Override
    @CircuitBreaker(name = "eagle-default")
    public boolean belongsTo(String tenant, String tokenId) {
        return read(() -> onlineUserClient.belongsTo(tenant, tokenId));
    }

    private static final java.util.regex.Pattern SAFE_REQUEST_ID =
            java.util.regex.Pattern.compile("[a-zA-Z0-9._:-]{1,128}");

    /**
     * 强制下线指定 token。不走熔断/降级——这是写操作，必须由调用方感知失败。
     */
    @Override
    public void forceLogout(String tokenId) {
        Long actor = SecurityUtils.getCurrentUserId();
        String request = MDC.get(ErrorResult.MDC_REQUEST_ID);
        if (actor == null || request == null || !SAFE_REQUEST_ID.matcher(request).matches()) {
            throw new IllegalStateException("强制下线缺少合法的已认证操作人或请求标识");
        }
        onlineUserClient.forceLogout(tokenId, actor, request);
    }

    private static <T> T read(Supplier<T> request) {
        try {
            return java.util.Objects.requireNonNull(request.get());
        } catch (RestClientException | CallNotPermittedException failure) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(failure);
        }
    }
}
