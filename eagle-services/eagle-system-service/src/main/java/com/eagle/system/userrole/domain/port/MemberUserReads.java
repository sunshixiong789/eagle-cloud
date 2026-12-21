package com.eagle.system.userrole.domain.port;

import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.repository.UserSummary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;

/** 用户读模型与权威成员资格在同库组合，非法租户编码拒绝访问。 */
public interface MemberUserReads {

    /** 返回指定租户活跃成员条件，供分页内容和总数共享。 */
    Specification<User> active(String tenant);

    /** 按租户、角色和分页排序返回活跃用户页，空角色返回空页。 */
    Page<User> byRole(String tenant, Long role, Pageable page);

    /** 按租户和分页排序返回最小用户投影，空租户返回空页。 */
    Page<UserSummary> summaries(String tenant, Pageable page);

    /** 按租户排除管理员账号，返回全部及指定时间起新增的活跃用户数。 */
    Counts counts(String tenant, String admin, LocalDateTime since);

    record Counts(long total, long recent) {}
}
