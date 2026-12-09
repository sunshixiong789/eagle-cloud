package com.eagle.system.userrole.domain.repository;

import com.eagle.system.userrole.domain.model.User;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.domain.Specification;

import java.util.Collection;

/**
 * 用户查询规格（Specification Pattern）
 * <p>
 * 职责：
 * <ul>
 *   <li>提供类型安全的动态查询条件构建</li>
 *   <li>支持条件组合（AND、OR）</li>
 *   <li>自动处理 null 值（null 条件会被忽略）</li>
 * </ul>
 * <p>
 * 使用方式：
 * <pre>
 * Specification&lt;User&gt; spec = Specification
 *     .where(UserSpecification.usernameLike("admin"))
 *     .and(UserSpecification.emailLike("@example.com"))
 *     .and(UserSpecification.nameLike("张三"));
 * List&lt;User&gt; users = userRepository.findAll(spec);
 * </pre>
 * <p>
 * 优势：
 * <ul>
 *   <li>避免字符串拼接 SQL，防止 SQL 注入</li>
 *   <li>编译期类型检查，减少运行时错误</li>
 *   <li>可复用的查询条件，易于维护</li>
 * </ul>
 */
public class UserSpecification {

    /**
     * 用户名模糊查询
     * <p>
     * 使用 LIKE '%username%' 进行模糊匹配
     *
     * @param username 用户名（null 时返回 null，该条件会被忽略）
     * @return JPA Specification
     */
    public static Specification<User> usernameLike(@Nullable String username) {
        return (root, query, cb) -> username == null ? null : cb.like(root.get("username"), "%" + username + "%");
    }

    /**
     * 邮箱模糊查询
     * <p>
     * 使用 LIKE '%email%' 进行模糊匹配
     *
     * @param email 邮箱（null 时返回 null，该条件会被忽略）
     * @return JPA Specification
     */
    public static Specification<User> emailLike(@Nullable String email) {
        return (root, query, cb) -> email == null ? null : cb.like(root.get("email"), "%" + email + "%");
    }

    /**
     * 姓名模糊查询
     * <p>
     * 使用 LIKE '%name%' 匹配用户档案中的真实姓名
     *
     * @param name 姓名（null 或空白时返回 null，该条件会被忽略）
     * @return JPA Specification
     */
    public static Specification<User> nameLike(@Nullable String name) {
        return (root, query, cb) -> name == null || name.isBlank()
                ? null : cb.like(root.get("profile").get("name"), "%" + name + "%");
    }

    /**
     * 排除指定用户名。
     *
     * @param username 用户名（null 或空白时返回 null，该条件会被忽略）
     * @return JPA Specification
     */
    public static Specification<User> usernameNotEqual(@Nullable String username) {
        return (root, query, cb) -> username == null || username.isBlank()
                ? null : cb.notEqual(cb.lower(root.get("username")), username.toLowerCase());
    }

    /**
     * 按认证账号 ID 集合过滤用户；集合为空时构造永假条件以实现 fail-closed。
     *
     * @param accountIds 认证账号 ID 集合（null 时返回 null，该条件会被忽略）
     * @return JPA Specification
     */
    public static Specification<User> accountIdIn(@Nullable Collection<Long> accountIds) {
        if (accountIds == null) {
            return (root, query, cb) -> null;
        }
        if (accountIds.isEmpty()) {
            return (root, query, cb) -> cb.disjunction();
        }
        return (root, query, cb) -> root.get("accountId").in(accountIds);
    }
}
