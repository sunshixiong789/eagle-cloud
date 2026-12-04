package com.eagle.idgenerator.generator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("号段 ID 生成器")
class SegmentIdGeneratorTest {

    private static final String BIZ_TAG = "sample";

    @Mock
    DataSource dataSource;
    @Mock
    Connection connection;
    @Mock
    PreparedStatement update;
    @Mock
    PreparedStatement select;
    @Mock
    ResultSet rows;

    @Test
    @DisplayName("首次取号才加载号段，耗尽后按数据库返回的新步长继续分配")
    void shouldLoadNextSegmentWhenCurrentSegmentIsExhausted() throws SQLException {
        SegmentIdGenerator generator = new SegmentIdGenerator(dataSource, BIZ_TAG);
        verifyNoInteractions(dataSource);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(startsWith("UPDATE "))).thenReturn(update);
        when(update.executeUpdate()).thenReturn(1);
        when(connection.prepareStatement(startsWith("SELECT "))).thenReturn(select);
        when(select.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getLong("max_id")).thenReturn(102L, 105L);
        when(rows.getInt("step")).thenReturn(2, 3);

        assertThat(generator.nextId()).isEqualTo(100L);
        assertThat(generator.nextIdStr()).isEqualTo("101");
        verify(dataSource).getConnection();

        assertThat(generator.nextId()).isEqualTo(102L);
        assertThat(generator.nextId()).isEqualTo(103L);
        assertThat(generator.nextId()).isEqualTo(104L);
        verify(dataSource, times(2)).getConnection();

        var order = inOrder(update, select);
        for (int segment = 0; segment < 2; segment++) {
            order.verify(update).setString(1, BIZ_TAG);
            order.verify(update).executeUpdate();
            order.verify(select).setString(1, BIZ_TAG);
            order.verify(select).executeQuery();
        }
        verify(rows, times(2)).close();
        verify(connection, times(2)).close();
    }

    @Test
    @DisplayName("业务标签没有对应号段时停止查询并释放连接")
    void shouldStopLoadingWhenBizTagDoesNotExist() throws SQLException {
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(startsWith("UPDATE "))).thenReturn(update);
        when(update.executeUpdate()).thenReturn(0);

        assertThatThrownBy(() -> new SegmentIdGenerator(dataSource, BIZ_TAG).nextId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No record found")
                .hasMessageContaining(BIZ_TAG);
        verifyNoInteractions(select);
        verify(update).close();
        verify(connection).close();
    }

    @Test
    @DisplayName("更新后未读到号段时报告缺失记录并释放结果集")
    void shouldRejectSegmentWhenSelectReturnsNoRows() throws SQLException {
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(startsWith("UPDATE "))).thenReturn(update);
        when(update.executeUpdate()).thenReturn(1);
        when(connection.prepareStatement(startsWith("SELECT "))).thenReturn(select);
        when(select.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(false);

        assertThatThrownBy(() -> new SegmentIdGenerator(dataSource, BIZ_TAG).nextId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot read segment info")
                .hasMessageContaining(BIZ_TAG);
        verify(rows).close();
        verify(select).close();
        verify(connection).close();
    }

    @Test
    @DisplayName("申请号段失败时保留 JDBC 异常，下次取号可以重新申请")
    void shouldRetryLoadingWhenPreviousAttemptFailed() throws SQLException {
        SQLException failure = new SQLException("connection unavailable");
        when(dataSource.getConnection()).thenThrow(failure).thenReturn(connection);
        when(connection.prepareStatement(startsWith("UPDATE "))).thenReturn(update);
        when(update.executeUpdate()).thenReturn(1);
        when(connection.prepareStatement(startsWith("SELECT "))).thenReturn(select);
        when(select.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getLong("max_id")).thenReturn(102L);
        when(rows.getInt("step")).thenReturn(2);
        SegmentIdGenerator generator = new SegmentIdGenerator(dataSource, BIZ_TAG);

        assertThatThrownBy(generator::nextId)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(BIZ_TAG)
                .hasCause(failure);
        assertThat(generator.nextId()).isEqualTo(100L);
        verify(dataSource, times(2)).getConnection();
    }
}
