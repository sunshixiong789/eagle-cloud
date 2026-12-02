package com.eagle.idgenerator.config;

import com.eagle.idgenerator.generator.IdGenerator;
import com.eagle.idgenerator.generator.NanoIdGenerator;
import com.eagle.idgenerator.generator.OrderNoGenerator;
import com.eagle.idgenerator.generator.SnowflakeIdGenerator;
import com.eagle.idgenerator.generator.TsidIdGenerator;
import com.eagle.idgenerator.generator.UuidIdGenerator;
import com.eagle.idgenerator.util.IdGeneratorFacade;
import com.eagle.idgenerator.util.IdGeneratorUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link IdGeneratorAutoConfiguration} 自动配置测试。
 */
@DisplayName("IdGeneratorAutoConfiguration")
class IdGeneratorAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IdGeneratorAutoConfiguration.class));

    @Test
    @DisplayName("引入即自动装配全部生成器与门面 Bean（默认 Snowflake）")
    void shouldRegisterAllGeneratorsAndFacadesByDefault() {
        contextRunner.run(context -> {
            assertThat(context)
                    .hasBean("snowflakeIdGenerator")
                    .hasSingleBean(UuidIdGenerator.class)
                    .hasSingleBean(TsidIdGenerator.class)
                    .hasSingleBean(NanoIdGenerator.class)
                    .hasBean("idGenerator")
                    .hasSingleBean(IdGeneratorUtil.class)
                    .hasSingleBean(OrderNoGenerator.class)
                    .hasSingleBean(IdGeneratorFacade.class);
            assertThat(context.getBean(IdGenerator.class))
                    .isSameAs(context.getBean("snowflakeIdGenerator", SnowflakeIdGenerator.class));
        });
    }

    @Test
    @DisplayName("eagle.id-generator.type=tsid 时切换默认 IdGenerator 为 TsidIdGenerator")
    void shouldSwitchDefaultIdGeneratorToTsid() {
        contextRunner
                .withPropertyValues("eagle.id-generator.type=tsid")
                .run(context -> assertThat(context.getBean(IdGenerator.class))
                        .isInstanceOf(TsidIdGenerator.class));
    }

    @Test
    @DisplayName("eagle.id-generator.type=uuid 时切换默认 IdGenerator 为 UuidIdGenerator")
    void shouldSwitchDefaultIdGeneratorToUuid() {
        contextRunner
                .withPropertyValues("eagle.id-generator.type=uuid")
                .run(context -> assertThat(context.getBean(IdGenerator.class))
                        .isInstanceOf(UuidIdGenerator.class));
    }
}
