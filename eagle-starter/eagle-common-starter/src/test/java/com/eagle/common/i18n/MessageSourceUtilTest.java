package com.eagle.common.i18n;

import com.eagle.common.config.EagleCommonAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContext;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("静态国际化消息解析")
class MessageSourceUtilTest {

    private Object previousSource;
    private LocaleContext previousLocaleContext;

    @BeforeEach
    void saveContext() {
        previousSource = ReflectionTestUtils.getField(MessageSourceUtil.class, "messageSource");
        previousLocaleContext = LocaleContextHolder.getLocaleContext();
    }

    @AfterEach
    void restoreContext() {
        ReflectionTestUtils.setField(MessageSourceUtil.class, "messageSource", previousSource);
        LocaleContextHolder.setLocaleContext(previousLocaleContext);
    }

    @Test
    @DisplayName("自动配置初始化后支持线程语言、显式语言与模板参数")
    void shouldResolveMessageWithRequestedLocaleWhenAutoConfigurationInitializesSource() {
        var source = new StaticMessageSource();
        source.addMessage("order.ready", Locale.ENGLISH, "Order is ready");
        source.addMessage("order.ready", Locale.CHINA, "订单已备好");
        source.addMessage("order.ready.with-id", Locale.ENGLISH, "Order {0} is ready");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        new EagleCommonAutoConfiguration(source).afterPropertiesSet();

        assertThat(MessageSourceUtil.getMessage("order.ready")).isEqualTo("Order is ready");
        assertThat(MessageSourceUtil.getMessage("order.ready.with-id", new Object[]{"O42"}))
                .isEqualTo("Order O42 is ready");
        assertThat(MessageSourceUtil.getMessage("order.ready", null, "fallback", Locale.CHINA))
                .isEqualTo("订单已备好");
    }

    @Test
    @DisplayName("语言资源没有对应键时使用调用方提供的降级文案")
    void shouldReturnDefaultMessageWhenMessageKeyIsMissing() {
        MessageSourceUtil.init(new StaticMessageSource());

        assertThat(MessageSourceUtil.getMessage("order.unknown", null, "Unknown order", Locale.ENGLISH))
                .isEqualTo("Unknown order");
        assertThat(MessageSourceUtil.getMessage("order.unknown")).isEmpty();
    }

    @Test
    @DisplayName("调用早于自动配置初始化时返回默认文案")
    void shouldReturnDefaultMessageWhenMessageSourceIsUninitialized() {
        ReflectionTestUtils.setField(MessageSourceUtil.class, "messageSource", null);

        assertThat(MessageSourceUtil.getMessage("order.unknown", null, "Unknown order", Locale.ENGLISH))
                .isEqualTo("Unknown order");
    }

    @Test
    @DisplayName("自定义消息源返回空值或抛出异常时使用默认文案")
    void shouldReturnDefaultMessageWhenCustomSourceCannotResolveMessage() {
        MessageSource source = mock(MessageSource.class);
        when(source.getMessage("order.unknown", null, "Unknown order", Locale.ENGLISH)).thenReturn(null);
        when(source.getMessage("order.unavailable", null, "Order unavailable", Locale.ENGLISH))
                .thenThrow(new IllegalStateException("catalog unavailable"));
        MessageSourceUtil.init(source);

        assertThat(MessageSourceUtil.getMessage("order.unknown", null, "Unknown order", Locale.ENGLISH))
                .isEqualTo("Unknown order");
        assertThat(MessageSourceUtil.getMessage("order.unavailable", null, "Order unavailable", Locale.ENGLISH))
                .isEqualTo("Order unavailable");
    }
}
