package com.eagle.monolith.config;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 已签收的单体规格。replicas 表示固定副本数或弹性扩缩上限。 */
@ConfigurationProperties("eagle.deployment")
record DeploymentContract(@Nullable String spec, int replicas, int pool, int allocated, int surge) {
}
