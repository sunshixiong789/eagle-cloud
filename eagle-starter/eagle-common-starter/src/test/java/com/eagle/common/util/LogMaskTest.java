package com.eagle.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("日志敏感字段脱敏")
class LogMaskTest {

    @ParameterizedTest
    @CsvSource(value = {"13800001234, 138****1234", "123456, ***", "NULL, ***"}, nullValues = "NULL")
    @DisplayName("手机号只保留首三位和末四位，过短或缺失时完全遮盖")
    void shouldMaskPhoneWhenValueIsPresentOrMissing(String input, String expected) {
        assertThat(LogMask.phone(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(value = {"alice@example.com, a***@example.com", "a@example.com, ***",
            "invalid, ***", "NULL, ***"}, nullValues = "NULL")
    @DisplayName("邮箱只公开首字符与域名，过短或无域名分隔符时完全遮盖")
    void shouldMaskEmailWhenValueIsPresentOrMissing(String input, String expected) {
        assertThat(LogMask.email(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(value = {"110101199001011234, 110***********1234", "1234567, ***",
            "NULL, ***"}, nullValues = "NULL")
    @DisplayName("证件号遮盖中间字符，过短或缺失时完全遮盖")
    void shouldMaskIdCardWhenValueIsPresentOrMissing(String input, String expected) {
        assertThat(LogMask.idCard(input)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(value = {"abcdefghijk, abcdefgh***", "abcdefg, ***", "NULL, ***"}, nullValues = "NULL")
    @DisplayName("令牌只保留前八位，过短或缺失时完全遮盖")
    void shouldMaskTokenWhenValueIsPresentOrMissing(String input, String expected) {
        assertThat(LogMask.token(input)).isEqualTo(expected);
    }
}
