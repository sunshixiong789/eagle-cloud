package com.eagle.audit.model;

import lombok.Builder;
import lombok.Data;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 审计日志条目。
 *
 * @author eagle
 */
@Data
@Builder
public class AuditLogEntry implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 租户 ID。
     */
    private @Nullable String tenantId;

    /**
     * 操作者 ID。
     */
    private @Nullable String operatorId;

    /**
     * 操作者名称。
     */
    private @Nullable String operatorName;

    /**
     * 所属模块。
     */
    private String module;

    /**
     * 操作描述。
     */
    private String action;

    /**
     * 请求参数（JSON）。
     */
    private @Nullable String requestArgs;

    /**
     * 返回结果（JSON）。
     */
    private @Nullable String responseData;

    /**
     * 客户端 IP。
     */
    private @Nullable String clientIp;

    /**
     * User-Agent。
     */
    private @Nullable String userAgent;

    /**
     * 操作耗时（毫秒）。
     */
    private long costMs;

    /**
     * 操作是否成功。
     */
    private boolean success;

    /**
     * 异常信息（失败时）。
     */
    private @Nullable String errorMessage;

    /**
     * 操作发生时间。
     */
    private LocalDateTime occurredAt;
}
