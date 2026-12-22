package com.eagle.system.operations.interfaces.controller;

import com.eagle.system.operations.application.service.MonitorApplicationService;
import com.eagle.system.operations.interfaces.dto.response.OnlineUserListResponse;
import com.eagle.system.operations.interfaces.dto.response.ServiceStatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.bind.annotation.RequestParam;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import java.util.List;

/**
 * 系统监控接口。
 * <p>
 * 服务器指标数据通过 Spring Boot Actuator 端点提供（/actuator/metrics、/actuator/health）。
 */
@Tag(name = "系统监控")
@RestController
@RequestMapping("/monitor")
@RequiredArgsConstructor
public class MonitorController {

    private final MonitorApplicationService monitorService;

    /**
     * 获取在线用户列表。
     *
     * @return 在线用户列表响应
     */
    @Operation(summary = "获取在线用户列表")
    @GetMapping("/online-users")
    @PreAuthorize("hasRole('admin')")
    public OnlineUserListResponse listOnlineUsers(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return OnlineUserListResponse.of(monitorService.listOnlineUsers(page, size));
    }

    /**
     * 强制下线指定用户。
     *
     * @param tokenId 目标用户 JWT JTI
     */
    @Operation(summary = "强制下线指定用户")
    @DeleteMapping("/online-users/{tokenId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('admin')")
    public void forceLogout(@PathVariable String tokenId) {
        monitorService.forceLogout(tokenId);
    }

    /**
     * 从注册中心拉取所有服务及其健康实例信息。
     *
     * @return 服务状态列表
     */
    @Operation(summary = "获取注册中心服务列表")
    @GetMapping("/services")
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public List<ServiceStatusResponse> listServices() {
        return monitorService.listServices().stream()
                .map(ServiceStatusResponse::of)
                .toList();
    }
}
