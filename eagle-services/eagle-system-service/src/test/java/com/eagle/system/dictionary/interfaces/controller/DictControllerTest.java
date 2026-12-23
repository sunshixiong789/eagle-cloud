package com.eagle.system.dictionary.interfaces.controller;

import com.eagle.common.exception.DomainException;
import com.eagle.system.dictionary.application.service.DictApplicationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("字典批量查询控制器参数规范化")
class DictControllerTest {

    @Mock
    private DictApplicationService dictApplicationService;

    @InjectMocks
    private DictController controller;

    @Test
    @DisplayName("批量查询字典应对 dictTypes 去重并排序后再调用应用服务")
    void shouldDeduplicateAndSortDictTypes() {
        when(dictApplicationService.getDictByTypes(List.of("ALPHA", "BETA"))).thenReturn(List.of());

        assertThat(controller.getDictByTypes(List.of("BETA", "ALPHA", "BETA", "   "))).isEmpty();

        verify(dictApplicationService).getDictByTypes(List.of("ALPHA", "BETA"));
    }

    @Test
    @DisplayName("批量查询字典超过 50 项或为空白时拒绝")
    void shouldRejectEmptyOrOversizedDictTypes() {
        List<String> oversized = IntStream.range(0, 51).mapToObj(i -> "T" + i).toList();

        assertThatThrownBy(() -> controller.getDictByTypes(List.of()))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> controller.getDictByTypes(List.of(" ", "")))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> controller.getDictByTypes(oversized))
                .isInstanceOf(DomainException.class);
        verifyNoInteractions(dictApplicationService);
    }
}
