package com.eagle.system.userrole.interfaces.dto.response;

import com.eagle.system.userrole.application.dto.UserView;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户响应对象
 *
 * @author eagle
 * @since 1.0.0
 */
@Schema(description = "用户响应")
public record UserResponse(

        @Schema(description = "用户ID", example = "1")
        Long id,

        @Schema(description = "认证账号ID", example = "10")
        Long accountId,

        @Schema(description = "用户名", example = "zhangsan")
        String username,

        @Schema(description = "手机号", example = "13800138000")
        @Nullable String phone,

        @Schema(description = "邮箱", example = "zhangsan@example.com")
        @Nullable String email,

        @Schema(description = "真实姓名", example = "张三")
        @Nullable String name,

        @Schema(description = "昵称", example = "小张")
        @Nullable String nickname,

        @Schema(description = "头像URL", example = "https://example.com/avatar.jpg")
        @Nullable String avatar,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "最后登录时间")
        @Nullable LocalDateTime lastLoginAt,

        @Schema(description = "当前是否在线")
        boolean online,

        @Schema(description = "登录状态：ONLINE 在线，OFFLINE 离线")
        @Nullable String loginStatus,

        @Schema(description = "账号是否已加入黑名单")
        boolean blacklisted,

        @Schema(description = "账号黑名单记录 ID")
        @Nullable Long blacklistId,

        @Schema(description = "已分配角色列表")
        @Nullable List<AssignedRoleResponse> roles
) {

    /** 从用户聚合根构造基础响应对象。 */
    public static UserResponse of(User user) {
        UserProfile profile = user.getProfile();
        return new UserResponse(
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

    /** 从应用层用户复合视图构造响应对象。 */
    public static UserResponse of(UserView view) {
        List<AssignedRoleResponse> roleResponses = view.roles() != null
                ? view.roles().stream().map(AssignedRoleResponse::of).toList()
                : null;
        return new UserResponse(
                view.id(),
                view.accountId(),
                view.username(),
                view.phone(),
                view.email(),
                view.name(),
                view.nickname(),
                view.avatar(),
                view.createdAt(),
                view.lastLoginAt(),
                view.online(),
                view.loginStatus(),
                view.blacklisted(),
                view.blacklistId(),
                roleResponses);
    }
}
