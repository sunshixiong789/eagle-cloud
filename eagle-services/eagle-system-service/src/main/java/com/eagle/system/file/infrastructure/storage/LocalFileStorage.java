package com.eagle.system.file.infrastructure.storage;

import com.eagle.common.exception.codes.FileErrorCode;
import com.eagle.system.file.domain.port.FileStoragePort;
import lombok.RequiredArgsConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

@RequiredArgsConstructor
class LocalFileStorage implements FileStoragePort {

    private final ObjectStorageProperties.Local properties;

    @Override
    public String upload(String bucket, String path, InputStream input, long size, String contentType) {
        Path target = Path.of(properties.getBasePath(), bucket, path);
        try {
            Files.createDirectories(target.getParent());
            // 同一保留键只会重放完全相同的内容。避免迟到的重放截断已经可下载的文件。
            try (var output = Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                input.transferTo(output);
            }
            return properties.getUrlPrefix() + "/" + bucket + "/" + path;
        } catch (IOException ex) {
            throw FileErrorCode.FILE_UPLOAD_ERROR.toServiceException(ex);
        }
    }

    @Override
    public InputStream download(String bucket, String path) {
        try {
            return Files.newInputStream(Path.of(properties.getBasePath(), bucket, path));
        } catch (IOException ex) {
            throw FileErrorCode.FILE_NOT_FOUND.toNotFoundException();
        }
    }
}
