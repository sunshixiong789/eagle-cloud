package com.eagle.auth.core.interfaces.dto.response;

import com.eagle.auth.core.domain.model.Blacklist;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 黑名单响应
 *
 * @author sunshixiong
 */
@Schema(description = "黑名单条目")
public record BlacklistResponse(

        @Schema(description = "黑名单ID", example = "1")
        Long id,

        @Schema(description = "黑名单类型", example = "PHONE")
        BlacklistType type,

        @Schema(description = "黑名单值", example = "13800138000")
        String value,

        @Schema(description = "加黑原因", example = "异常账号")
        @Nullable String reason,

        @Schema(description = "过期时间", example = "2026-06-01T00:00:00")
        @Nullable LocalDateTime expiresAt,

        @Schema(description = "操作员ID", example = "1001")
        @Nullable Long operatorId,

        @Schema(description = "操作员名称", example = "admin")
        @Nullable String operatorName,

        @Schema(description = "创建时间", example = "2026-05-19T10:00:00")
        LocalDateTime createTime
) {
    /** 从黑名单聚合根构造响应对象。 */
    public static BlacklistResponse of(Blacklist blacklist) {
        return new BlacklistResponse(
                blacklist.getId(),
                blacklist.getType(),
                blacklist.getValue(),
                blacklist.getReason(),
                blacklist.getExpiresAt(),
                blacklist.getOperatorId(),
                blacklist.getOperatorName(),
                blacklist.getCreateTime());
    }
}
