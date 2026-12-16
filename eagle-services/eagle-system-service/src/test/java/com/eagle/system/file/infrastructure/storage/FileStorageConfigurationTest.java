package com.eagle.system.file.infrastructure.storage;

import com.eagle.system.file.domain.port.FileStoragePort;
import io.minio.MinioClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class FileStorageConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(FileStorageConfiguration.class);

    @Test
    void usesLocalStorageByDefault() {
        contextRunner.run(context -> assertThat(context)
                .hasSingleBean(FileStoragePort.class)
                .hasSingleBean(LocalFileStorage.class)
                .doesNotHaveBean(MinioClient.class));
    }

    @Test
    @DisplayName("生产集群拒绝本机文件卷，单体仍允许本地存储")
    void shouldRejectLocalStorageWhenClusterRunsInProduction() {
        var production = contextRunner.withPropertyValues("spring.profiles.active=prod", "eagle.storage.type=local");
        production.run(context -> assertThat(context.getStartupFailure())
                .hasRootCauseMessage("System 生产集群要求使用共享对象存储，请配置 eagle.storage.type=minio"));
        production.withPropertyValues("eagle.deployment.mode=monolith", "eagle.deployment.replicas=2")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage("System 生产集群要求使用共享对象存储，请配置 eagle.storage.type=minio"));
        production.withPropertyValues("eagle.deployment.mode=monolith")
                .run(context -> assertThat(context).hasSingleBean(LocalFileStorage.class));
    }

    @Test
    @DisplayName("缺少对象存储凭据时启动即失败")
    void shouldFailFastWhenMinioCredentialsAreMissing() {
        contextRunner.withPropertyValues("eagle.storage.type=minio")
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseMessage("必须配置对象存储访问标识"));
    }

    @Test
    void selectsMinioWithExistingStorageProperties() {
        contextRunner.withPropertyValues(
                        "eagle.storage.type=minio",
                        "eagle.storage.minio.endpoint=http://127.0.0.1:9000",
                        "eagle.storage.minio.access-key=test-access-key",
                        "eagle.storage.minio.secret-key=test-secret-key")
                .run(context -> assertThat(context)
                        .hasSingleBean(FileStoragePort.class)
                        .hasSingleBean(MinioFileStorage.class)
                        .hasSingleBean(MinioClient.class)
                        .doesNotHaveBean(LocalFileStorage.class));
    }
}
