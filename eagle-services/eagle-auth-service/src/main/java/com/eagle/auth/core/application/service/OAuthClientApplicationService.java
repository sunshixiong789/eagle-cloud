package com.eagle.auth.core.application.service;

import com.eagle.auth.core.application.command.CreateOAuthClientCommand;
import com.eagle.auth.core.application.command.UpdateOAuthClientCommand;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.OAuthClient;
import com.eagle.auth.core.domain.repository.OAuthClientRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/**
 * OAuth2 客户端应用服务
 * <p>
 * 编排领域对象完成客户端管理用例
 *
 * @author sunshixiong
 */
@Service
@RequiredArgsConstructor
public class OAuthClientApplicationService {

    private final OAuthClientRepository oAuthClientRepository;
    private final PasswordEncoder passwordEncoder;

    /**
     * 创建客户端
     *
     * @param command 创建命令
     * @return 客户端领域实体
     */
    @Transactional(rollbackFor = Exception.class)
    public OAuthClient createClient(CreateOAuthClientCommand command) {
        if (oAuthClientRepository.existsByClientId(command.clientId())) {
            throw AuthErrorCode.CLIENT_ID_EXISTS.toConflictException();
        }

        String encodedSecret = null;
        if (command.clientSecret() != null && !command.clientSecret().isBlank()) {
            encodedSecret = passwordEncoder.encode(command.clientSecret());
        }

        OAuthClient client = OAuthClient.create(
                command.clientId(),
                encodedSecret,
                command.clientName(),
                joinSet(command.clientAuthenticationMethods()),
                joinRequiredSet(command.authorizationGrantTypes()),
                joinSet(command.redirectUris()),
                joinSet(command.scopes())
        );

        client.updateTokenSettings(
                command.accessTokenTtlSeconds(),
                command.refreshTokenTtlSeconds()
        );
        client.updateClientSettings(
                command.requireProofKey(),
                command.requireAuthorizationConsent()
        );

        return oAuthClientRepository.save(client);
    }

    /**
     * 更新客户端
     *
     * @param id      客户端主键 ID
     * @param command 更新命令
     * @return 客户端领域实体
     */
    @Transactional(rollbackFor = Exception.class)
    public OAuthClient updateClient(Long id, UpdateOAuthClientCommand command) {
        OAuthClient client = oAuthClientRepository.findById(id)
                .orElseThrow(AuthErrorCode.CLIENT_NOT_FOUND::toNotFoundException);

        String encodedSecret = null;
        if (command.clientSecret() != null && !command.clientSecret().isBlank()) {
            encodedSecret = passwordEncoder.encode(command.clientSecret());
        }

        client.updateInfo(
                command.clientName(),
                encodedSecret,
                joinSet(command.clientAuthenticationMethods()),
                joinSet(command.authorizationGrantTypes()),
                joinSet(command.redirectUris()),
                joinSet(command.scopes())
        );
        client.updateTokenSettings(
                command.accessTokenTtlSeconds(),
                command.refreshTokenTtlSeconds()
        );
        client.updateClientSettings(
                command.requireProofKey(),
                command.requireAuthorizationConsent()
        );

        return oAuthClientRepository.save(client);
    }

    /**
     * 删除客户端
     *
     * @param id 客户端主键 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteClient(Long id) {
        if (!oAuthClientRepository.existsById(id)) {
            throw AuthErrorCode.CLIENT_NOT_FOUND.toNotFoundException();
        }
        oAuthClientRepository.deleteById(id);
    }

    /**
     * 查询单个客户端
     *
     * @param id 客户端主键 ID
     * @return 客户端领域实体
     */
    @Transactional(readOnly = true)
    public OAuthClient getClientById(Long id) {
        return oAuthClientRepository.findById(id)
                .orElseThrow(AuthErrorCode.CLIENT_NOT_FOUND::toNotFoundException);
    }

    /**
     * 分页查询客户端列表
     *
     * @param pageable 分页参数
     * @return 客户端分页结果
     */
    @Transactional(readOnly = true)
    public Page<OAuthClient> queryClients(Pageable pageable) {
        return oAuthClientRepository.findAll(pageable);
    }

    /**
     * 启用客户端
     *
     * @param id 客户端主键 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void enableClient(Long id) {
        OAuthClient client = oAuthClientRepository.findById(id)
                .orElseThrow(AuthErrorCode.CLIENT_NOT_FOUND::toNotFoundException);
        client.enable();
        oAuthClientRepository.save(client);
    }

    /**
     * 禁用客户端
     *
     * @param id 客户端主键 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void disableClient(Long id) {
        OAuthClient client = oAuthClientRepository.findById(id)
                .orElseThrow(AuthErrorCode.CLIENT_NOT_FOUND::toNotFoundException);
        client.disable();
        oAuthClientRepository.save(client);
    }

    private String joinRequiredSet(@Nullable Set<String> set) {
        String joined = joinSet(set);
        return joined != null ? joined : "";
    }

    private @Nullable String joinSet(@Nullable Set<String> set) {
        if (set == null || set.isEmpty()) {
            return null;
        }
        return String.join(",", set);
    }
}
