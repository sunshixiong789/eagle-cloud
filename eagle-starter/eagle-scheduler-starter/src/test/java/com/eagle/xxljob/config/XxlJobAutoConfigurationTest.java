package com.eagle.xxljob.config;

import com.eagle.xxljob.properties.XxlJobProperties;
import com.eagle.xxljob.support.LocalXxlJobScheduler;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.util.ReflectionTestUtils.getField;

/**
 * {@link XxlJobAutoConfiguration} 单元测试。
 *
 * <p>直接校验执行器 Bean 装配属性，不触发 {@code SmartInitializingSingleton} 端口绑定。
 */
@DisplayName("XxlJobAutoConfiguration")
class XxlJobAutoConfigurationTest {

    @Test
    @DisplayName("显式配置的全部执行器属性均传给 XXL-Job 执行器")
    void shouldCreateXxlJobExecutorWithConfiguredProperties() {
        XxlJobProperties props = new XxlJobProperties();
        props.setAdminAddresses("http://scheduler.example/xxl-job-admin,http://backup.example/xxl-job-admin");
        props.setAccessToken("fixture-token");
        props.setAppName("sample-job");
        props.setIp("192.0.2.10");
        props.setPort(9999);
        props.setLogPath("/tmp/xxl-job");
        props.setLogRetentionDays(14);

        XxlJobSpringExecutor executor = new XxlJobAutoConfiguration().xxlJobExecutor(props);

        assertThat(executor.getAppname()).isEqualTo("sample-job");
        assertThat(executor.getAccessToken()).isEqualTo("fixture-token");
        assertThat(executor.getPort()).isEqualTo(9999);
        assertThat(getField(executor, "adminAddresses"))
                .isEqualTo("http://scheduler.example/xxl-job-admin,http://backup.example/xxl-job-admin");
        assertThat(getField(executor, "ip")).isEqualTo("192.0.2.10");
        assertThat(getField(executor, "logPath")).isEqualTo("/tmp/xxl-job");
        assertThat(getField(executor, "logRetentionDays")).isEqualTo(14);
    }

    @Test
    @DisplayName("省略可选配置时保留默认管理地址、自动端口和日志策略")
    void shouldPassDefaultSettingsWhenExecutorPropertiesAreOmitted() {
        XxlJobSpringExecutor executor = new XxlJobAutoConfiguration().xxlJobExecutor(new XxlJobProperties());

        assertThat(executor.getPort()).isZero();
        assertThat(executor.getAccessToken()).isEmpty();
        assertThat(getField(executor, "adminAddresses")).isEqualTo("http://localhost:8080/xxl-job-admin");
        assertThat(getField(executor, "ip")).isEqualTo("");
        assertThat(getField(executor, "logPath")).isEqualTo("/data/applogs/xxl-job/jobhandler");
        assertThat(getField(executor, "logRetentionDays")).isEqualTo(30);
    }

    @Test
    @DisplayName("执行器依赖不在类路径时跳过 XXL-Job 自动装配")
    void shouldSkipConfigurationWhenExecutorClassIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(XxlJobAutoConfiguration.class))
                .withClassLoader(new FilteredClassLoader(XxlJobSpringExecutor.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean("xxlJobExecutor")
                        .doesNotHaveBean(LocalXxlJobScheduler.class)
                        .doesNotHaveBean(XxlJobProperties.class));
    }

    @Test
    @DisplayName("mode=local 时不创建 XXL-Job 执行器而启用 LocalXxlJobScheduler")
    void shouldUseLocalSchedulerWhenModeIsLocal() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(XxlJobAutoConfiguration.class))
                .withBean(SampleJobBean.class)
                .withPropertyValues(
                        "eagle.xxl-job.mode=local",
                        "eagle.xxl-job.local-pool-size=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(XxlJobSpringExecutor.class);
                    assertThat(context).hasSingleBean(LocalXxlJobScheduler.class);
                    LocalXxlJobScheduler scheduler = context.getBean(LocalXxlJobScheduler.class);
                    assertThat(scheduler.registeredJobNames()).containsExactly("sampleJob");
                });
    }

    static class SampleJobBean {
        @XxlJob("sampleJob")
        public void execute() {
        }
    }
}
