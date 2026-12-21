package com.eagle.system.file.domain.port;

import com.eagle.system.file.domain.model.FileMetadata;
import java.util.Set;

/** 文件读写可见范围。 */
public interface FileScopePort {
    /**
     * 从当前身份和有效成员关系解析范围。
     * @return 当前租户与允许的上传者，无法确认身份时拒绝访问
     */
    Scope current();

    record Scope(String tenantId, boolean all, Set<String> owners) {
        public Scope {
            owners = Set.copyOf(owners);
        }

        public boolean permits(FileMetadata file) {
            return permitsUploader(file.getTenantId(), file.getUploadedBy());
        }

        public boolean permitsUploader(@org.jspecify.annotations.Nullable String tenant, String uploader) {
            return tenantId.equals(tenant) && (all || owners.contains(uploader));
        }
    }
}
