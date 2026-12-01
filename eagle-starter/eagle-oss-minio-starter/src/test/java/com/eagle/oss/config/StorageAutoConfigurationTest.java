package com.eagle.oss.config;

import com.eagle.oss.properties.StorageProperties;
import com.eagle.oss.service.LocalStorageServiceImpl;
import com.eagle.oss.service.MinioStorageServiceImpl;
import com.eagle.oss.service.StorageService;
import io.minio.MinioClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link StorageAutoConfiguration} 自动配置测试。
 */
@DisplayName("StorageAutoConfiguration")
class StorageAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(StorageAutoConfiguration.class));

    @Test
    @DisplayName("默认装配 LocalStorageServiceImpl")
    void shouldRegisterLocalStorageByDefault(@TempDir Path tempDir) {
        contextRunner
                .withPropertyValues("eagle.storage.local.base-path=" + tempDir)
                .run(context -> assertThat(context)
                        .hasSingleBean(StorageService.class)
                        .hasSingleBean(LocalStorageServiceImpl.class)
                        .doesNotHaveBean(MinioClient.class)
                        .doesNotHaveBean(MinioStorageServiceImpl.class)
                        .getBean(StorageProperties.class)
                        .satisfies(props -> assertThat(props.getType()).isEqualTo("local")));
    }

    @Test
    @DisplayName("配置 type=minio 时装配 MinioClient 与 MinioStorageServiceImpl")
    void shouldRegisterMinioStorageWhenConfigured() {
        contextRunner
                .withPropertyValues(
                        "eagle.storage.type=minio",
                        "eagle.storage.minio.endpoint=http://127.0.0.1:9000",
                        "eagle.storage.minio.access-key=minioadmin",
                        "eagle.storage.minio.secret-key=minioadmin")
                .run(context -> assertThat(context)
                        .hasSingleBean(MinioClient.class)
                        .hasSingleBean(StorageService.class)
                        .hasSingleBean(MinioStorageServiceImpl.class)
                        .doesNotHaveBean(LocalStorageServiceImpl.class));
    }
}
