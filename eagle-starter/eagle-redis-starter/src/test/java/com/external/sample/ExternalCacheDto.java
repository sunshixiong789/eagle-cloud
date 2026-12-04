package com.external.sample;

import java.time.LocalDateTime;

/**
 * 模拟外部独立业务服务（非 com.eagle.* 包）的缓存对象。
 */
public record ExternalCacheDto(String orderNo, LocalDateTime createdAt) {
}
