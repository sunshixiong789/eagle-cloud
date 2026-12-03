package com.eagle.system.file.infrastructure.storage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "eagle.storage")
class ObjectStorageProperties {

    private String type = "local";
    private final Minio minio = new Minio();
    private final Local local = new Local();

    @Getter
    @Setter
    static class Minio {
        private String endpoint = "http://localhost:9000";
        private String accessKey = "";
        private String secretKey = "";
    }

    @Getter
    @Setter
    static class Local {
        private String basePath = "/data/eagle/storage";
        private String urlPrefix = "http://localhost:8080/storage";
    }
}
