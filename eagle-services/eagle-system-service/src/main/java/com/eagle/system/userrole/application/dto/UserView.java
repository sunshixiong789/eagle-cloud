package com.eagle.system.userrole.application.dto;

import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户列表复合视图（聚合本地用户、角色、登录历史与 auth-service 账号态）。
 *
 * @param id          用户 ID
 * @param accountId   认证账号 ID
 * @param username    用户名
 * @param phone       手机号
 * @param email       邮箱
 * @param name        真实姓名
 * @param nickname    昵称
 * @param avatar      头像 URL
 * @param createdAt   创建时间
 * @param lastLoginAt 最后登录时间
 * @param online      当前是否在线
 * @param loginStatus 登录状态（ONLINE / OFFLINE）
 * @param blacklisted 是否在黑名单
 * @param blacklistId 黑名单记录 ID
 * @param roles       已分配角色列表
 */
public record UserView(
        Long id,
        Long accountId,
        String username,
        @Nullable String phone,
        @Nullable String email,
        @Nullable String name,
        @Nullable String nickname,
        @Nullable String avatar,
        LocalDateTime createdAt,
        @Nullable LocalDateTime lastLoginAt,
        boolean online,
        @Nullable String loginStatus,
        boolean blacklisted,
        @Nullable Long blacklistId,
        @Nullable List<AssignedRoleView> roles
) {

    /** 从用户聚合根构造基础视图对象。 */
    public static UserView of(User user) {
        UserProfile profile = user.getProfile();
        return new UserView(
                user.getId(),
                user.getAccountId(),
                user.getUsername(),
                null,
                user.getEmail(),
                profile != null ? profile.getName() : null,
                profile != null ? profile.getNickname() : null,
                profile != null ? profile.getAvatar() : null,
                user.getCreateTime(),
                null,
                false,
                null,
                false,
                null,
                null);
    }

    /** 补齐跨聚合富化字段。 */
    public UserView withEnrichment(List<AssignedRoleView> assignedRoles,
                                   @Nullable LocalDateTime lastLogin,
                                   boolean isOnline,
                                   boolean isBlacklisted,
                                   @Nullable Long blacklistRecordId) {
        return new UserView(id, accountId, username, phone, email, name, nickname, avatar,
                createdAt, lastLogin, isOnline, isOnline ? "ONLINE" : "OFFLINE",
                isBlacklisted, blacklistRecordId, assignedRoles);
    }

    /** 补齐 auth-service 的权威手机号。 */
    public UserView withPhone(@Nullable String accountPhone) {
        return new UserView(id, accountId, username, accountPhone, email, name, nickname, avatar,
                createdAt, lastLoginAt, online, loginStatus, blacklisted, blacklistId, roles);
    }
}
