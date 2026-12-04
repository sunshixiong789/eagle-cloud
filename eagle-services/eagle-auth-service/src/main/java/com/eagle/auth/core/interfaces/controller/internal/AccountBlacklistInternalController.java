package com.eagle.auth.core.interfaces.controller.internal;

import com.eagle.auth.core.domain.port.AccountBlacklistInfo;
import com.eagle.auth.core.domain.port.AccountBlacklistPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * 账号黑名单相关的内部 API（仅供 system-service 通过服务发现调用）。
 *
 * <p>由本服务校验调用方机器令牌及接口所需的 OAuth2 scope。
 *
 * @author sunshixiong
 */
@RestController
@RequestMapping("/internal/account-blacklist")
@RequiredArgsConstructor
public class AccountBlacklistInternalController {

    private final AccountBlacklistPort accountBlacklistPort;

    /**
     * 查询某账号当前生效的黑名单记录。无记录时返回 204 No Content。
     */
    @GetMapping("/{accountId}")
    public ResponseEntity<AccountBlacklistInfo> findAccountBlacklist(@PathVariable Long accountId) {
        return accountBlacklistPort.findAccountBlacklist(accountId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /**
     * 批量查询多个账号当前生效的黑名单记录。未命中黑名单的账号不返回。
     */
    @PostMapping("/batch")
    public List<AccountBlacklistInfo> findAccountBlacklists(@Valid @RequestBody AccountBatchRequest request) {
        return accountBlacklistPort.findAccountBlacklists(request.accountIds());
    }

    /**
     * 批量账号黑名单查询请求。
     */
    public record AccountBatchRequest(@NotEmpty @Size(max = 100) Set<@NotNull Long> accountIds) {
    }
}
