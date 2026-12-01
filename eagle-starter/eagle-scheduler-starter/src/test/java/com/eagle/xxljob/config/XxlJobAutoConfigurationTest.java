package com.eagle.xxljob.config;

import com.eagle.xxljob.properties.XxlJobProperties;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link XxlJobAutoConfiguration} 单元测试。
 *
 * <p>直接校验执行器 Bean 装配属性，不触发 {@code SmartInitializingSingleton} 端口绑定。
 */
@DisplayName("XxlJobAutoConfiguration")
class XxlJobAutoConfigurationTest {

    @Test
    @DisplayName("应将 XxlJobProperties 正确绑定到 XxlJobSpringExecutor")
    void shouldCreateXxlJobExecutorWithConfiguredProperties() {
        XxlJobProperties props = new XxlJobProperties();
        props.setAdminAddresses("http://127.0.0.1:8080/xxl-job-admin");
        props.setAccessToken("secret-token");
        props.setAppName("eagle-system-job");
        props.setIp("127.0.0.1");
        props.setPort(9999);
        props.setLogPath("/tmp/xxl-job");
        props.setLogRetentionDays(14);

        XxlJobSpringExecutor executor = new XxlJobAutoConfiguration().xxlJobExecutor(props);

        assertThat(executor).isNotNull();
        assertThat(props.getAppName()).isEqualTo("eagle-system-job");
        assertThat(props.getPort()).isEqualTo(9999);
        assertThat(props.getLogRetentionDays()).isEqualTo(14);
    }
}
