package com.eagle.build.scaffold;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * 新微服务可选按需装配的能力开关。
 */
public enum ScaffoldFeature {

    JPA("jpa", "eagle-data-jpa-starter"),
    REDIS("redis", "eagle-redis-starter"),
    AMQP("amqp", "eagle-amqp-starter"),
    IDEMPOTENCY("idempotency", "eagle-idempotency-starter"),
    ID_GENERATOR("id-generator", "eagle-id-generator-starter"),
    RESILIENCE("resilience", "eagle-resilience-starter"),
    AUDIT_LOG("audit-log", "eagle-audit-log-starter"),
    ENCRYPT("encrypt", "eagle-encrypt-starter"),
    SCHEDULER("scheduler", "eagle-scheduler-starter"),
    OUTBOX("outbox", "eagle-outbox-starter");

    private final String cliName;
    private final String starterArtifact;

    ScaffoldFeature(String cliName, String starterArtifact) {
        this.cliName = cliName;
        this.starterArtifact = starterArtifact;
    }

    public String cliName() {
        return cliName;
    }

    public String starterArtifact() {
        return starterArtifact;
    }

    /**
     * 解析逗号分隔的特性列表并自动展开传递依赖（例如 {@code idempotency -> redis}、{@code outbox -> jpa}）。
     *
     * @param csv 逗号分隔特性列表，为空时返回空集合
     * @return 展开后的特性集合
     */
    public static Set<ScaffoldFeature> parseCsv(String csv) {
        EnumSet<ScaffoldFeature> selected = EnumSet.noneOf(ScaffoldFeature.class);
        if (csv == null || csv.isBlank()) {
            return selected;
        }
        for (String token : csv.split(",")) {
            String normalized = token.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            if (normalized.isEmpty()) {
                continue;
            }
            selected.add(fromCliName(normalized));
        }
        if (selected.contains(IDEMPOTENCY)) {
            selected.add(REDIS);
        }
        if (selected.contains(OUTBOX)) {
            selected.add(JPA);
        }
        return EnumSet.copyOf(selected);
    }

    private static ScaffoldFeature fromCliName(String cliName) {
        for (ScaffoldFeature feature : values()) {
            if (feature.cliName.equals(cliName)) {
                return feature;
            }
        }
        throw new IllegalArgumentException("未知特性: '" + cliName + "'");
    }
}
