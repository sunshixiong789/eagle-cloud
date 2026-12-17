package com.eagle.system.file.infrastructure.storage;

import com.eagle.system.file.domain.port.FileStoragePort;
import io.minio.MinioClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ObjectStorageProperties.class)
class FileStorageConfiguration {

    @Bean
    @ConditionalOnProperty(name = "eagle.storage.type", havingValue = "minio")
    MinioClient minioClient(ObjectStorageProperties properties) {
        ObjectStorageProperties.Minio minio = properties.getMinio();
        Assert.hasText(minio.getEndpoint(), "必须配置共享对象存储地址");
        Assert.hasText(minio.getAccessKey(), "必须配置对象存储访问标识");
        Assert.hasText(minio.getSecretKey(), "必须配置对象存储凭据");
        var client = MinioClient.builder()
                .endpoint(minio.getEndpoint())
                .credentials(minio.getAccessKey(), minio.getSecretKey())
                .build();
        client.setTimeout(2000, 10000, 5000);
        return client;
    }

    @Bean
    @ConditionalOnProperty(name = "eagle.storage.type", havingValue = "minio")
    FileStoragePort minioFileStorage(MinioClient minioClient) {
        return new MinioFileStorage(minioClient);
    }

    @Bean
    @ConditionalOnProperty(name = "eagle.storage.type", havingValue = "local", matchIfMissing = true)
    FileStoragePort localFileStorage(ObjectStorageProperties properties, Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("prod"))
                && (!"monolith".equalsIgnoreCase(environment.getProperty("eagle.deployment.mode"))
                || environment.getProperty("eagle.deployment.replicas", Integer.class, 1) != 1)) {
            throw new IllegalStateException("System 生产集群要求使用共享对象存储，请配置 eagle.storage.type=minio");
        }
        return new LocalFileStorage(properties.getLocal());
    }
}
