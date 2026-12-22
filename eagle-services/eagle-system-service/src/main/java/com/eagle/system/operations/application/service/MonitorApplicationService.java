package com.eagle.system.operations.application.service;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.exception.codes.OperationErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.operations.application.dto.OnlineUserListView;
import com.eagle.system.operations.application.dto.OnlineUserView;
import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 监控应用服务：在线用户管理、服务注册中心探测。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MonitorApplicationService {

    private final OnlineSessionPort onlineSessions;
    private final ServiceDiscoveryProbePort serviceDiscoveryProbe;

    // -------------------------------------------------------------------------
    // 在线用户
    // -------------------------------------------------------------------------

    public OnlineUserListView listOnlineUsers(int page, int size) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean global = !TenantRuntime.isEnabled() || isPlatformSuperAdmin(auth);
        String tenant = global ? null : TenantContextHolder.getTenantId();
        if (!global && (tenant == null || tenant.isBlank())) {
            return new OnlineUserListView(0, List.of());
        }
        var sessions = onlineSessions.page(tenant, page, size);
        var infos = global ? sessions.users() : tenantSessions(sessions.users());
        List<OnlineUserView> users = infos.stream()
                .collect(Collectors.toMap(
                        this::onlineUserDedupKey,
                        Function.identity(),
                        MonitorApplicationService::pickLatestSession,
                        LinkedHashMap::new))
                .values()
                .stream()
                .map(info -> new OnlineUserView(
                        info.tokenId(),
                        info.userId(),
                        info.username(),
                        info.ip(),
                        info.loginTime(),
                        info.lastActiveTime(),
                        info.browser(),
                        info.os()))
                .toList();
        if (infos.size() != sessions.users().size() || users.size() != Math.clamp(
                sessions.totalCount() - (long) page * size, 0, size)) {
            throw com.eagle.common.exception.codes.CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
        }
        return new OnlineUserListView(sessions.totalCount(), users);
    }

    /** 平台管理员选中租户时，看板仍只统计当前租户。下游故障直接上抛，禁止缓存残缺统计。 */
    public long countOnlineUsers() {
        if (!TenantRuntime.isEnabled()) {
            return onlineSessions.count(null);
        }
        String tenant = TenantContextHolder.getTenantId();
        return tenant == null || tenant.isBlank() ? 0 : onlineSessions.count(tenant);
    }

    private String onlineUserDedupKey(OnlineUserSnapshot info) {
        if (info.userId() != null) {
            return "u:" + info.userId();
        }
        // userId 缺失退化到 username;username 也缺失退化到 tokenId(此时无法去重,保留原条目)
        return "n:" + (info.username() != null ? info.username() : info.tokenId());
    }

    private static OnlineUserSnapshot pickLatestSession(OnlineUserSnapshot existing,
                                                        OnlineUserSnapshot incoming) {
        LocalDateTime a = existing.loginTime();
        LocalDateTime b = incoming.loginTime();
        if (a == null) {
            return incoming;
        }
        if (b == null) {
            return existing;
        }
        return b.isAfter(a) ? incoming : existing;
    }

    @AuditLog(module = "系统监控", action = "强制下线用户", logArgs = false)
    public void forceLogout(String tokenId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String currentJti = getCurrentJti(auth);
        if (currentJti != null && currentJti.equals(tokenId)) {
            throw OperationErrorCode.OPERATION_NOT_ALLOWED.toDomainException();
        }
        if (TenantRuntime.isEnabled() && !isPlatformSuperAdmin(auth)) {
            String currentTenantId = TenantContextHolder.getTenantId();
            if (currentTenantId == null || currentTenantId.isBlank()) {
                throw OperationErrorCode.OPERATION_NOT_ALLOWED.toDomainException();
            }
            boolean sameTenantSession = onlineSessions.belongsTo(currentTenantId, tokenId);
            if (!sameTenantSession) {
                throw OperationErrorCode.OPERATION_NOT_ALLOWED.toDomainException();
            }
        }
        onlineSessions.forceLogout(tokenId);
    }

    // -------------------------------------------------------------------------
    // 服务注册中心监控
    // -------------------------------------------------------------------------

    /**
     * 查询所有已注册服务及其实例运行状态和指标。
     *
     * @return 服务状态快照列表（含 CPU/内存指标）
     */
    public List<ServiceDiscoveryProbePort.ServiceStatusSnapshot> listServices() {
        return serviceDiscoveryProbe.listServices();
    }

    private List<OnlineUserSnapshot> tenantSessions(List<OnlineUserSnapshot> infos) {
        if (!TenantRuntime.isEnabled()) {
            return infos;
        }
        String currentTenantId = TenantContextHolder.getTenantId();
        if (currentTenantId == null || currentTenantId.isBlank()) {
            return List.of();
        }
        return infos.stream()
                .filter(info -> currentTenantId.equals(info.tenantId()))
                .toList();
    }

    private boolean isPlatformSuperAdmin(@Nullable Authentication auth) {
        if (auth == null) {
            return false;
        }
        String superAdminRole = SecurityConstants.ROLE_START + "super_admin";
        return auth.getAuthorities().stream()
                .anyMatch(authority -> superAdminRole.equals(authority.getAuthority()));
    }

    private @Nullable String getCurrentJti(@Nullable Authentication auth) {
        if (auth != null && auth.getCredentials() instanceof Jwt jwt) {
            return jwt.getId();
        }
        return null;
    }
}
