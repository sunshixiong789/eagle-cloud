package com.eagle.system.log.domain.model;


import com.eagle.datajpa.base.TenantBaseEntity;
import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 日志
 *
 * @author sunshixiong
 */

@Getter
@Entity
@Table(name = "sys_log", comment = "系统日志表",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_sys_log_event_id", columnNames = "event_id")
        },
        indexes = {
                @Index(name = "idx_sys_log_tenant_type", columnList = "tenant_id, log_type"),
                @Index(name = "idx_sys_log_tenant_create_time", columnList = "tenant_id, create_time"),
                @Index(name = "idx_sys_log_tenant_user", columnList = "tenant_id, user_id")
        })
@NoArgsConstructor
public class SysLog extends TenantBaseEntity {

    @NotNull(message = "日志类型不能为空")
    @Column(nullable = false, length = 20, comment = "日志类型")
    @Enumerated(EnumType.STRING)
    private LogType logType;

    @NotBlank(message = "日志标题不能为空")
    @Size(max = 255, message = "日志标题长度不能超过255个字符")
    @Column(nullable = false, length = 255, comment = "日志标题")
    private String title;

    @Column(comment = "用户ID")
    private @Nullable Long userId;

    @Size(max = 64, message = "用户名长度不能超过64个字符")
    @Column(length = 64, comment = "用户名")
    private @Nullable String username;

    @Size(max = 50, message = "IP地址长度不能超过50个字符")
    @Column(length = 50, comment = "请求IP地址")
    private @Nullable String remoteAddr;

    @Size(max = 500, message = "用户代理长度不能超过500个字符")
    @Column(length = 500, comment = "用户代理")
    private @Nullable String userAgent;

    @Size(max = 500, message = "请求URI长度不能超过500个字符")
    @Column(length = 500, comment = "请求URI")
    private @Nullable String requestUri;

    @Size(max = 10, message = "请求方法长度不能超过10个字符")
    @Column(length = 10, comment = "请求方法")
    private @Nullable String method;

    @Column(columnDefinition = "TEXT", comment = "请求参数")
    private @Nullable String params;

    @Column(columnDefinition = "TEXT", comment = "响应结果")
    private @Nullable String result;

    @Column(comment = "执行时间(毫秒)")
    private @Nullable Long time;

    @Column(columnDefinition = "TEXT", comment = "异常信息")
    private @Nullable String exception;

    @Size(max = 64, message = "服务ID长度不能超过64个字符")
    @Column(length = 64, comment = "服务ID")
    private @Nullable String serviceId;

    @NotNull(message = "日志状态不能为空")
    @Column(nullable = false, length = 20, comment = "日志状态")
    @Enumerated(EnumType.STRING)
    private LogStatus status;

    @Size(max = 64, message = "事件ID长度不能超过64个字符")
    @Column(name = "event_id", length = 64, comment = "事件ID(MQ 幂等键)")
    private @Nullable String eventId;

    private SysLog(LogType logType, String title, @Nullable Long userId, @Nullable String username,
                   @Nullable String remoteAddr, @Nullable String userAgent,
                   @Nullable String requestUri, @Nullable String method,
                   @Nullable String params, @Nullable String result, @Nullable Long time,
                   @Nullable String exception, @Nullable String serviceId,
                   LogStatus status, @Nullable String eventId) {
        this.logType = logType;
        this.title = title;
        this.userId = userId;
        this.username = username;
        this.remoteAddr = remoteAddr;
        this.userAgent = userAgent;
        this.requestUri = requestUri;
        this.method = method;
        this.params = params;
        this.result = result;
        this.time = time;
        this.exception = exception;
        this.serviceId = serviceId;
        this.status = status;
        this.eventId = eventId;
    }

    /**
     * 创建业务操作日志记录(来自审计切面)。
     *
     * @param title      日志标题
     * @param userId     操作员 ID
     * @param username   操作员名
     * @param remoteAddr 客户端 IP
     * @param userAgent  User-Agent
     * @param params     请求参数
     * @param result     响应结果
     * @param costMs     耗时毫秒
     * @param exception  异常信息
     * @param serviceId  服务 ID
     * @param status     日志状态
     * @return 操作日志实体
     */
    public static SysLog createOperationLog(String title, @Nullable Long userId, @Nullable String username,
                                            @Nullable String remoteAddr, @Nullable String userAgent,
                                            @Nullable String params, @Nullable String result, @Nullable Long costMs,
                                            @Nullable String exception, @Nullable String serviceId,
                                            LogStatus status) {
        return new SysLog(LogType.OPERATION, title, userId, username, remoteAddr, userAgent,
                null, null, params, result, costMs, exception, serviceId, status, null);
    }

    /**
     * 创建登录日志记录(来自 auth-service MQ 事件)。
     *
     * @param title      日志标题
     * @param eventId    MQ 事件 ID(用于幂等去重,DB 唯一约束)
     * @param userId     账户 ID
     * @param username   用户名
     * @param remoteAddr 客户端 IP
     * @param userAgent  User-Agent
     * @param exception  失败原因
     * @param serviceId  事件源服务 ID
     * @param status     日志状态
     * @return 登录日志实体
     */
    public static SysLog createLoginLog(String title, @Nullable String eventId, @Nullable Long userId,
                                        @Nullable String username, @Nullable String remoteAddr,
                                        @Nullable String userAgent, @Nullable String exception,
                                        @Nullable String serviceId, LogStatus status) {
        return new SysLog(LogType.LOGIN, title, userId, username, remoteAddr, userAgent,
                "/login", "POST", null, null, null, exception, serviceId, status, eventId);
    }
}
