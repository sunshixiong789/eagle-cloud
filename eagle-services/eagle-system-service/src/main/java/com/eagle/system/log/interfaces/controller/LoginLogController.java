package com.eagle.system.log.interfaces.controller;

import com.eagle.system.log.application.service.LoginLogQueryApplicationService;
import com.eagle.system.log.interfaces.dto.request.LoginLogQueryRequest;
import com.eagle.system.log.interfaces.dto.response.LoginLogStatsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "系统监控")
@RestController
@RequestMapping("/monitor")
@RequiredArgsConstructor
public class LoginLogController {

    private final LoginLogQueryApplicationService loginLogQueryService;

    /**
     * 查询登录日志（含今日统计）。
     *
     * @param request  查询条件
     * @param pageable 分页参数
     * @return 登录日志统计响应
     */
    @Operation(summary = "查询登录日志")
    @GetMapping("/login-logs")
    @PreAuthorize("hasRole('admin')")
    public LoginLogStatsResponse queryLoginLogs(LoginLogQueryRequest request,
                                                @ParameterObject
                                                @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                                @PageableDefault Pageable pageable) {
        return LoginLogStatsResponse.of(loginLogQueryService.queryLoginLogs(request.toQuery(), pageable));
    }
}
