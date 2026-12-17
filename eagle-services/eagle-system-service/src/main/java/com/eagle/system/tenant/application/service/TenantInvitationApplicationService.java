package com.eagle.system.tenant.application.service;

import com.eagle.system.tenant.application.command.AddTenantMemberCommand;
import com.eagle.system.tenant.application.dto.TenantMemberView;
import com.eagle.system.tenant.domain.model.TenantInvitation;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.port.InvitationRolePort;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.repository.TenantInvitationRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = Exception.class)
public class TenantInvitationApplicationService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final TenantInvitationRepository invitations;
    private final TenantRepository tenants;
    private final TenantAccountLifecyclePort accounts;
    private final InvitationRolePort roles;
    private final TenantMemberApplicationService members;

    public record Issued(Long id, String token, LocalDateTime expiresAt) {
        @Override
        public String toString() {
            return "Issued[id=" + id + "]";
        }
    }

    public Issued issue(String tenantId, Long roleId) {
        lockAvailable(tenantId);
        roles.requireOrdinaryRole(tenantId, roleId);
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = HexFormat.of().formatHex(random);
        var invitation = invitations.save(new TenantInvitation(tenantId, digest(token), roleId,
                LocalDateTime.now().plusDays(1)));
        return new Issued(invitation.getId(), token, invitation.getExpiresAt());
    }

    public void revoke(String tenantId, Long id) {
        lockAvailable(tenantId);
        invitations.findByTenantIdAndId(tenantId, id)
                .orElseThrow(TenantErrorCode.INVITATION_UNAVAILABLE::toDomainException).revoke();
    }

    public TenantMemberView accept(String token, Long accountId) {
        String hash = digest(token);
        String tenant = invitations.resolveTenant(hash)
                .orElseThrow(TenantErrorCode.INVITATION_UNAVAILABLE::toDomainException);
        // 与注销、直接添加共用账号 → 租户锁序。持锁后再加载可变邀请，避免读到一级缓存的旧状态。
        accounts.lockForMembership(accountId);
        lockAvailable(tenant);
        var invitation = invitations.findByTenantIdAndTokenDigest(tenant, hash)
                .orElseThrow(TenantErrorCode.INVITATION_UNAVAILABLE::toDomainException);
        invitation.accept(accountId, LocalDateTime.now());
        roles.requireOrdinaryRole(tenant, invitation.getRoleId());
        return members.addMember(tenant, new AddTenantMemberCommand(accountId, Set.of(invitation.getRoleId()), false));
    }

    private void lockAvailable(String tenantId) {
        tenants.findByTenantIdForUpdate(tenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException).assertAvailable(LocalDateTime.now());
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
