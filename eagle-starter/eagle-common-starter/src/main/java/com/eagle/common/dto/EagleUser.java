package com.eagle.common.dto;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashMap;


/**
 * Eagle 系统用户认证信息
 * <p>
 * 扩展 Spring Security 的 User 类，添加业务所需的用户信息。
 * Long 类型 ID 使用 ToStringSerializer 防止前端 JavaScript 精度丢失。
 *
 * @author eagle
 */
@Getter
public class EagleUser extends User {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 扩展属性，方便存放 OAuth2 上下文相关信息
     */
    private final HashMap<String, Serializable> attributes = new HashMap<>();

    /**
     * 用户 ID（序列化为 String 防止前端精度丢失）
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private final @Nullable Long id;

    /**
     * 用户姓名
     */
    private final @Nullable String name;

    /**
     * 手机号
     */
    private final @Nullable String phone;

    /**
     * 头像 URL
     */
    private final @Nullable String avatar;

    /**
     * 所属租户 ID
     */
    private final @Nullable String tenantId;

    public EagleUser(@Nullable Long id, String username, String password, @Nullable String name,
                     @Nullable String phone, @Nullable String avatar, boolean enabled,
                     boolean accountNonExpired, boolean credentialsNonExpired, boolean accountNonLocked,
                     Collection<? extends GrantedAuthority> authorities) {
        this(id, username, password, name, phone, avatar, enabled,
                accountNonExpired, credentialsNonExpired, accountNonLocked, authorities, null);
    }

    public EagleUser(@Nullable Long id, String username, String password, @Nullable String name,
                     @Nullable String phone, @Nullable String avatar, boolean enabled,
                     boolean accountNonExpired, boolean credentialsNonExpired, boolean accountNonLocked,
                     Collection<? extends GrantedAuthority> authorities, @Nullable String tenantId) {
        super(username, password, enabled, accountNonExpired, credentialsNonExpired, accountNonLocked, authorities);
        this.id = id;
        this.name = name;
        this.phone = phone;
        this.avatar = avatar;
        this.tenantId = tenantId;
    }

    public EagleUser(@Nullable Long id, String username, String password, @Nullable String name,
                     @Nullable String phone, @Nullable String avatar,
                     Collection<? extends GrantedAuthority> authorities) {
        this(id, username, password, name, phone, avatar, authorities, null);
    }

    public EagleUser(@Nullable Long id, String username, String password, @Nullable String name,
                     @Nullable String phone, @Nullable String avatar,
                     Collection<? extends GrantedAuthority> authorities, @Nullable String tenantId) {
        this(id, username, password, name, phone, avatar, true, true, true, true, authorities, tenantId);
    }
}
