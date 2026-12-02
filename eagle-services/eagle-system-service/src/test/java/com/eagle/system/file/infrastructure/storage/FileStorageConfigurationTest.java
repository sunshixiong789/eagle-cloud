package com.eagle.system.file.infrastructure.storage;

import com.eagle.system.file.domain.port.FileStoragePort;
import io.minio.MinioClient;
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
