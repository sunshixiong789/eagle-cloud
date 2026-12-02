package com.eagle.system.log.domain.repository;

import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;

import java.time.LocalDateTime;

/**
 * 日志列表查询投影（CQRS 读模型）。
 *
 * <p>避免加载 {@code params / result / exception} 等 TEXT 字段，
 * 仅返回前端列表展示所需的最小字段集——单条记录体积可下降 90%+，
 * 大列表响应吞吐显著提升。</p>
 *
 * <p>使用 Spring Data JPA 接口投影 + {@link org.springframework.data.jpa.repository.JpaSpecificationExecutor#findBy}
 * 流式 API，编译期类型安全，无需手动映射。</p>
 *
 * @author sunshixiong
 */
public interface LogSummary {

    /**
     * 日志 ID。
     */
    Long getId();

    /**
     * 日志类型（登录、操作、异常等）。
     */
    LogType getLogType();

    /**
     * 日志标题或操作摘要。
     */
    String getTitle();

    /**
     * 操作人用户 ID（匿名或系统操作可能为空）。
     */
    Long getUserId();

    /**
     * 操作人用户名。
     */
    String getUsername();

    /**
     * 客户端远端 IP 地址。
     */
    String getRemoteAddr();

    /**
     * 请求 URI 路径。
     */
    String getRequestUri();

    /**
     * HTTP 请求方法。
     */
    String getMethod();

    /**
     * 请求执行耗时（毫秒）。
     */
    Long getTime();

    /**
     * 产生日志的来源服务标识。
     */
    String getServiceId();

    /**
     * 日志执行状态（成功或失败）。
     */
    LogStatus getStatus();

    /**
     * 日志记录创建时间。
     */
    LocalDateTime getCreateTime();
}
