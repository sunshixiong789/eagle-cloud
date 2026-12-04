package com.eagle.common.security;

import com.eagle.common.dto.EagleUser;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * 业务服务单元测试用安全上下文助手（通过 {@code testFixtures('com.eagle:eagle-common-starter')} 引入）。
 *
 * <p>快速构造 {@link EagleUser} 并设置/恢复 {@link SecurityContextHolder}，避免各服务测试手写样板代码。
 */
public final class EagleSecurityTestSupport {

    private EagleSecurityTestSupport() {
    }

    /**
     * 构造测试用 {@link EagleUser}；角色名不带 {@code ROLE_} 或 {@code SCOPE_} 前缀时自动补齐 {@code ROLE_}。
     *
     * @param id       用户 ID
     * @param username 用户名
     * @param roles    角色或权限标识列表
     * @return 测试用户主体
     */
    public static EagleUser user(Long id, String username, String... roles) {
        List<GrantedAuthority> authorities = Arrays.stream(roles)
                .map(role -> role.startsWith("ROLE_") || role.startsWith("SCOPE_") ? role : "ROLE_" + role)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
        return new EagleUser(id, username, "N/A", username, null, null, authorities);
    }

    /**
     * 将指定 {@link EagleUser} 写入当前线程 {@link SecurityContextHolder}。
     *
     * @param user 测试用户主体
     */
    public static void setCurrentUser(EagleUser user) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }

    /**
     * 清空当前线程 {@link SecurityContextHolder}。
     */
    public static void clear() {
        SecurityContextHolder.clearContext();
    }

    /**
     * 在指定用户上下文中执行无返回值测试逻辑，结束后自动恢复原 {@link SecurityContext}。
     *
     * @param user   测试用户主体
     * @param action 待执行逻辑
     */
    public static void runAs(EagleUser user, Runnable action) {
        callAs(user, () -> {
            action.run();
            return null;
        });
    }

    /**
     * 在指定用户上下文中执行有返回值测试逻辑，结束后自动恢复原 {@link SecurityContext}。
     *
     * @param user     测试用户主体
     * @param supplier 待执行逻辑
     * @param <T>      返回值类型
     * @return 执行结果
     */
    public static <T> T callAs(EagleUser user, Supplier<T> supplier) {
        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            setCurrentUser(user);
            return supplier.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
