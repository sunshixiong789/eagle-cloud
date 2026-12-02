package com.eagle.system.file.infrastructure.storage;

import com.eagle.system.file.domain.port.FileStoragePort;
import io.minio.MinioClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ObjectStorageProperties.class)
class FileStorageConfiguration {

    @Bean
    @ConditionalOnProperty(name = "eagle.storage.type", havingValue = "minio")
    MinioClient minioClient(ObjectStorageProperties properties) {
        ObjectStorageProperties.Minio minio = properties.getMinio();
        return MinioClient.builder()
                .endpoint(minio.getEndpoint())
                .credentials(minio.getAccessKey(), minio.getSecretKey())
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "eagle.storage.type", havingValue = "minio")
    FileStoragePort minioFileStorage(MinioClient minioClient) {
        return new MinioFileStorage(minioClient);
    }

    @Bean
    @ConditionalOnProperty(name = "eagle.storage.type", havingValue = "local", matchIfMissing = true)
    FileStoragePort localFileStorage(ObjectStorageProperties properties) {
        return new LocalFileStorage(properties.getLocal());
    }
}
