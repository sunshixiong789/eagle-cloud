package com.eagle.system.file.infrastructure.storage;

import com.eagle.common.exception.codes.FileErrorCode;
import com.eagle.system.file.domain.port.FileStoragePort;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import lombok.RequiredArgsConstructor;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

@RequiredArgsConstructor
class MinioFileStorage implements FileStoragePort {

    private final MinioClient minioClient;

    @Override
    public String upload(String bucket, String path, InputStream input, long size, String contentType) {
        try {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(path)
                    .stream(input, size, -1L)
                    .contentType(contentType)
                    .build());
            return minioClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .bucket(bucket)
                    .object(path)
                    .method(Http.Method.GET)
                    .expiry(7, TimeUnit.DAYS)
                    .build());
        } catch (Exception ex) {
            throw FileErrorCode.FILE_UPLOAD_ERROR.toServiceException(ex);
        }
    }

    @Override
    public InputStream download(String bucket, String path) {
        try {
            return minioClient.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(path)
                    .build());
        } catch (Exception ex) {
            throw FileErrorCode.FILE_NOT_FOUND.toNotFoundException();
        }
    }
}
