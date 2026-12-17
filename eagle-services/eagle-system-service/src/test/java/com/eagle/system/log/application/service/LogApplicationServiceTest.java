package com.eagle.system.log.application.service;

import com.eagle.common.exception.AppException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.exception.codes.DataErrorCode;
import com.eagle.system.log.application.command.LogSearchQuery;
import com.eagle.system.log.domain.model.SysLog;
import com.eagle.system.log.domain.model.enums.LogErrorCode;
import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.repository.LogRepository;
import com.eagle.system.log.domain.repository.LogSummary;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogApplicationServiceTest {

    private static final Long ID = 100L;

    @Mock
    LogRepository logRepository;
    @InjectMocks
    LogApplicationService service;

    private static SysLog sampleLog() {
        return SysLog.createOperationLog("操作", 1L, "alice", "127.0.0.1", "UA",
                "{}", "ok", 10L, null, "system", LogStatus.SUCCESS);
    }

    @Nested
    @DisplayName("getLogById")
    class GetById {
        @Test
        @DisplayName("应返回Log")
        void shouldReturnLog() {
            SysLog log = sampleLog();
            when(logRepository.findById(ID)).thenReturn(Optional.of(log));
            assertSame(log, service.getLogById(ID));
        }

        @Test
        @DisplayName("缺失时应抛出")
        void shouldThrowWhenMissing() {
            when(logRepository.findById(ID)).thenReturn(Optional.empty());
            AppException ex = assertThrows(NotFoundException.class, () -> service.getLogById(ID));
            assertEquals(LogErrorCode.LOG_NOT_FOUND, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("queryLogs")
    class QueryLogs {
        @Test
        @DisplayName("应查询普通")
        void shouldQueryPlain() {
            Page<SysLog> page = new PageImpl<>(List.of(sampleLog()));
            when(logRepository.findAll(any(PageRequest.class))).thenReturn(page);
            assertEquals(1, service.queryLogs(PageRequest.of(0, 10)).getTotalElements());
        }

        @Test
        @DisplayName("应应用Spec")
        void shouldApplySpec() {
            Page<SysLog> page = new PageImpl<>(List.of(sampleLog()));
            when(logRepository.findAll(ArgumentMatchers.<Specification<SysLog>>notNull(), any(PageRequest.class)))
                    .thenReturn(page);
            LogSearchQuery query = new LogSearchQuery(null, null, "alice", null, null, null, null);
            assertEquals(1, service.queryLogs(query, PageRequest.of(0, 10)).getTotalElements());
        }

        @Test
        @DisplayName("应查询Summaries")
        void shouldQuerySummaries() {
            LogSummary summary = org.mockito.Mockito.mock(LogSummary.class);
            Page<LogSummary> page = new PageImpl<>(List.of(summary));
            when(logRepository.findLogSummariesBy(ArgumentMatchers.<Specification<SysLog>>notNull(), any(PageRequest.class)))
                    .thenReturn(page);
            assertEquals(1, service.queryLogSummaries(
                    new LogSearchQuery(null, null, null, null, null, null, null), PageRequest.of(0, 10))
                    .getTotalElements());
        }
    }

    @Nested
    @DisplayName("exportLogs")
    class Export {
        @Test
        @DisplayName("TooMany时应抛出")
        void shouldThrowWhenTooMany() {
            when(logRepository.count(ArgumentMatchers.<Specification<SysLog>>notNull())).thenReturn(10_001L);
            HttpServletResponse resp = new MockHttpServletResponse();
            AppException ex = assertThrows(DomainException.class,
                    () -> service.exportLogs(
                            new LogSearchQuery(null, null, null, null, null, null, null), "xlsx", resp));
            assertEquals(DataErrorCode.EXPORT_LIMIT_EXCEEDED, ex.getErrorCode());
        }

        @Test
        @DisplayName("应写入空Xlsx")
        void shouldWriteEmptyXlsx() throws Exception {
            when(logRepository.count(ArgumentMatchers.<Specification<SysLog>>notNull())).thenReturn(0L);
            MockHttpServletResponse resp = new MockHttpServletResponse();
            service.exportLogs(new LogSearchQuery(null, null, null, null, null, null, null), "xlsx", resp);
            assertTrue(resp.getContentAsByteArray().length > 0);
            assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    resp.getContentType());
        }
    }

    @Test
    @DisplayName("导出多行日志时 CSV 保留分隔符、换行与双引号，Excel 兼容历史缺失字段")
    void shouldPreserveEscapedColumnsWhenExportingLogs() throws Exception {
        var row = sampleLog();
        org.springframework.test.util.ReflectionTestUtils.setField(row, "id", ID);
        org.springframework.test.util.ReflectionTestUtils.setField(row, "createTime",
                java.time.LocalDateTime.of(2026, 1, 1, 12, 0));
        org.springframework.test.util.ReflectionTestUtils.setField(row, "title", "标题,含\"引号\"");
        org.springframework.test.util.ReflectionTestUtils.setField(row, "requestUri", "/hello\nworld");
        var legacy = org.mockito.Mockito.mock(SysLog.class);
        var quoted = org.mockito.Mockito.mock(SysLog.class);
        when(quoted.getTitle()).thenReturn("仅\"引号");
        when(quoted.getRequestUri()).thenReturn("/plain");
        when(logRepository.count(ArgumentMatchers.<Specification<SysLog>>notNull())).thenReturn(3L);
        when(logRepository.findAll(ArgumentMatchers.<Specification<SysLog>>notNull(), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(row, legacy, quoted)));
        var query = new LogSearchQuery(null, null, null, null, null, null, null);

        var csv = new MockHttpServletResponse();
        service.exportLogs(query, "CSV", csv);
        org.assertj.core.api.Assertions.assertThat(csv.getContentAsString())
                .startsWith("\uFEFFID,").contains("\"标题,含\"\"引号\"\"\"", "\"/hello\nworld\"", "\"仅\"\"引号\"", "/plain");
        var excel = new MockHttpServletResponse();
        service.exportLogs(query, "xlsx", excel);
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new java.io.ByteArrayInputStream(excel.getContentAsByteArray()))) {
            var sheet = book.getSheet("日志");
            assertEquals(4, sheet.getPhysicalNumberOfRows());
            assertEquals("标题,含\"引号\"", sheet.getRow(1).getCell(2).getStringCellValue());
            assertEquals(0.0, sheet.getRow(2).getCell(0).getNumericCellValue());
            assertEquals("", sheet.getRow(2).getCell(8).getStringCellValue());
        }
    }

    @Test
    @DisplayName("无匹配记录时 CSV 仅保留带编码标识的表头")
    void shouldReturnOnlyHeaderWhenExportIsEmpty() throws Exception {
        var csv = new MockHttpServletResponse();
        service.exportLogs(new LogSearchQuery(null, null, null, null, null, null, null), "csv", csv);
        assertEquals(1L, csv.getContentAsString().lines().count());
        assertTrue(csv.getContentAsString().startsWith("\uFEFFID,"));
    }
}
