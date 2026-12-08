package com.eagle.audit.interfaces.controller;

import com.eagle.audit.application.AuditLogApplicationService;
import com.eagle.audit.interfaces.dto.AuditLogQueryRequest;
import com.eagle.audit.interfaces.dto.AuditLogResponse;
import com.eagle.common.exception.NotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link AuditLogController} 单元测试。
 */
@DisplayName("AuditLogController 查询端点")
class AuditLogControllerTest {

    @Test
    @DisplayName("query 委托应用服务分页返回；getById 命中返回详情，未命中抛 NotFoundException")
    void shouldDelegateQueryAndHandleGetById() {
        AuditLogApplicationService service = mock(AuditLogApplicationService.class);
        AuditLogController controller = new AuditLogController(service);

        AuditLogResponse dto = new AuditLogResponse(
                10L, "order-service", "0", "1001", "alice", "订单", "创建",
                "{}", "{}", "127.0.0.1", "UA", 15L, true, null, LocalDateTime.now());
        AuditLogQueryRequest req = new AuditLogQueryRequest();
        PageRequest pageable = PageRequest.of(0, 20);
        when(service.query(req, pageable)).thenReturn(new PageImpl<>(List.of(dto)));
        when(service.getById(10L)).thenReturn(Optional.of(dto));
        when(service.getById(99L)).thenReturn(Optional.empty());

        Page<AuditLogResponse> page = controller.query(req, pageable);
        assertThat(page.getContent()).containsExactly(dto);
        assertThat(controller.getById(10L)).isEqualTo(dto);
        assertThatThrownBy(() -> controller.getById(99L)).isInstanceOf(NotFoundException.class);
    }
}
