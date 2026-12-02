package com.eagle.system.file.domain.port;

import java.io.InputStream;

public interface FileStoragePort {

    String upload(String bucket, String path, InputStream input, long size, String contentType);

    InputStream download(String bucket, String path);
}
