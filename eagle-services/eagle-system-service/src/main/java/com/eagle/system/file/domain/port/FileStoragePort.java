package com.eagle.system.file.domain.port;

import java.io.InputStream;

/**
 * 对象文件存储驱动端口（Driven Port）。
 *
 * <p>屏蔽本地文件系统与 MinIO 对象存储的实现差异，为文件领域提供统一上传与下载契约。</p>
 */
public interface FileStoragePort {

    /**
     * 上传文件流至指定存储桶与对象路径。同一键只接受同一份内容，允许并发重放。
     *
     * @param bucket      存储桶名称
     * @param path        对象存储相对路径
     * @param input       待上传的文件输入流
     * @param size        文件字节大小
     * @param contentType 文件 MIME 类型
     * @return 可访问的文件 URL 或预签名地址；上传失败时抛出 {@code ServiceException}
     */
    String upload(String bucket, String path, InputStream input, long size, String contentType);

    /**
     * 下载指定存储桶与对象路径对应的文件流。
     *
     * @param bucket 存储桶名称
     * @param path   对象存储相对路径
     * @return 文件内容输入流（由调用方负责关闭）；文件不存在或读取失败时抛出 {@code NotFoundException}
     */
    InputStream download(String bucket, String path);
}
