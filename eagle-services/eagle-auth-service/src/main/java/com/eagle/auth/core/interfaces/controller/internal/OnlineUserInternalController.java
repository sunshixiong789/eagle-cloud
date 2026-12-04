package com.eagle.auth.core.interfaces.controller.internal;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * 在线用户相关的内部 API（仅供 system-service 通过服务发现调用）。
 *
 * <p>由本服务校验调用方机器令牌及接口所需的 OAuth2 scope。
 *
 * @author sunshixiong
 */
@RestController
@RequestMapping("/internal/online-users")
@RequiredArgsConstructor
public class OnlineUserInternalController {

    private final OnlineUserPort onlineUserPort;

    /**
     * 列出所有在线用户。
     */
    @GetMapping
    public List<OnlineUserInfo> listOnlineUsers() {
        return onlineUserPort.listOnlineUsers();
    }

    /**
     * 反查某账号当前所有在线 JTI（空集合表示未在线）。
     */
    @GetMapping("/by-account/{accountId}")
    public List<String> listJtisByAccount(@PathVariable Long accountId) {
        return onlineUserPort.listJtisByAccount(accountId);
    }

    /**
     * 批量筛选当前存在有效在线会话的账号 ID 集合。
     */
    @PostMapping("/online-account-ids")
    public Set<Long> findOnlineAccountIds(@Valid @RequestBody AccountBatchRequest request) {
        return onlineUserPort.findOnlineAccountIds(request.accountIds());
    }

    /**
     * 强制下线指定 token。
     */
    @DeleteMapping("/{tokenId}")
    public void forceLogout(@PathVariable String tokenId) {
        onlineUserPort.forceLogout(tokenId);
    }

    /**
     * 批量账号在线状态查询请求。
     */
    public record AccountBatchRequest(@NotEmpty @Size(max = 100) Set<@NotNull Long> accountIds) {
    }
}
