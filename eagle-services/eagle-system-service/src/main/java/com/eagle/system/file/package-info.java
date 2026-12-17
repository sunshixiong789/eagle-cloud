/**
 * 文件管理模块（File Bounded Context）
 * <p>
 * 职责：业务文件的元数据管理与对象存储集成（上传、下载、软删除）。
 * <p>
 * 通过 {@link com.eagle.system.file.domain.port.FileStoragePort} 访问底层存储。
 * 配置 {@code eagle.storage.type} 选择本地文件系统或 MinIO。
 * <p>
 * <strong>依赖约束</strong>
 * <ul>
 *   <li>通过 {@code userrole::query} 读取有效数据范围</li>
 *   <li>不依赖 auth / base 模块：文件归属仅按 uploaded_by（user id）追踪，跨域查询走 Port</li>
 * </ul>
 *
 * @author sunshixiong
 */
@ApplicationModule(
        displayName = "文件管理模块",
        allowedDependencies = {"userrole::query", "tenant::query"}
)
package com.eagle.system.file;

import org.springframework.modulith.ApplicationModule;
