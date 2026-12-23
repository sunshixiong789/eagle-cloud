package com.eagle.build.scaffold;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Eagle Cloud 微服务脚手架代码与配置生成器（同时支持仓库内 {@code in-repo} 与外部独立仓库 {@code standalone} 模式）。
 */
public final class ServiceScaffoldGenerator {

    private final Path repoRoot;

    public ServiceScaffoldGenerator(Path repoRoot) {
        this.repoRoot = repoRoot;
    }

    /**
     * 按 {@link ScaffoldSpec} 生成微服务工程并返回生成文件数量及接入清单。
     *
     * @param spec 生成参数
     * @return 生成结果摘要
     * @throws IOException 文件读写失败
     */
    public GenerateResult generate(ScaffoldSpec spec) throws IOException {
        Path targetDir = spec.targetDir().toAbsolutePath().normalize();
        ensureTargetWritable(targetDir, spec.force());
        Files.createDirectories(targetDir);

        List<Path> createdFiles = new ArrayList<>();
        writeBuildFiles(spec, targetDir, createdFiles);
        writeJavaSources(spec, targetDir, createdFiles);
        writeResources(spec, targetDir, createdFiles);
        writeTestSources(spec, targetDir, createdFiles);
        writeReadme(spec, targetDir, createdFiles);
        writeAgentGuidance(spec, targetDir, createdFiles);

        return new GenerateResult(targetDir, List.copyOf(createdFiles), buildIntegrationChecklist(spec));
    }

    private void ensureTargetWritable(Path targetDir, boolean force) throws IOException {
        if (!Files.exists(targetDir)) {
            return;
        }
        if (!Files.isDirectory(targetDir)) {
            throw new IllegalStateException("目标路径已存在且不是目录: " + targetDir);
        }
        try (Stream<Path> entries = Files.list(targetDir)) {
            if (entries.findAny().isPresent() && !force) {
                throw new IllegalStateException(
                        "目标目录非空，拒绝覆盖（如确认覆盖请传 --force 或 -Pforce=true）: " + targetDir);
            }
        }
    }

    private void writeBuildFiles(ScaffoldSpec spec, Path targetDir, List<Path> createdFiles) throws IOException {
        if (spec.mode() == ScaffoldMode.IN_REPO) {
            writeFile(targetDir.resolve("build.gradle"), renderInRepoBuildGradle(spec), createdFiles);
            return;
        }
        String projectName = targetDir.getFileName() != null && !targetDir.getFileName().toString().isBlank()
                ? targetDir.getFileName().toString()
                : spec.serviceArtifactName();
        writeFile(targetDir.resolve("settings.gradle"), renderStandaloneSettingsGradle(projectName), createdFiles);
        writeFile(targetDir.resolve("build.gradle"), renderStandaloneBuildGradle(spec), createdFiles);
        copyStandaloneSupportFiles(targetDir, createdFiles);
    }

    private void copyStandaloneSupportFiles(Path targetDir, List<Path> createdFiles) throws IOException {
        Path dockerfileSrc = repoRoot.resolve("eagle-services/Dockerfile");
        if (Files.exists(dockerfileSrc)) {
            copyFile(dockerfileSrc, targetDir.resolve("Dockerfile"), createdFiles);
        }
        copyIfExists(repoRoot.resolve("gradlew"), targetDir.resolve("gradlew"), true, createdFiles);
        copyIfExists(repoRoot.resolve("gradlew.bat"), targetDir.resolve("gradlew.bat"), false, createdFiles);
        copyIfExists(repoRoot.resolve("gradle/wrapper/gradle-wrapper.jar"),
                targetDir.resolve("gradle/wrapper/gradle-wrapper.jar"), false, createdFiles);
        copyIfExists(repoRoot.resolve("gradle/wrapper/gradle-wrapper.properties"),
                targetDir.resolve("gradle/wrapper/gradle-wrapper.properties"), false, createdFiles);
    }

    private void writeJavaSources(ScaffoldSpec spec, Path targetDir, List<Path> createdFiles) throws IOException {
        Path pkgRoot = targetDir.resolve("src/main/java").resolve(spec.packagePath());
        Path moduleRoot = pkgRoot.resolve(spec.module());

        writeFile(pkgRoot.resolve("package-info.java"), renderRootPackageInfo(spec), createdFiles);
        writeFile(pkgRoot.resolve(spec.applicationClassName() + ".java"), renderApplicationClass(spec), createdFiles);
        writeFile(moduleRoot.resolve("package-info.java"), renderModulePackageInfo(spec), createdFiles);
        writeFile(moduleRoot.resolve("domain/model/enums/package-info.java"),
                renderNullMarkedPackageInfo(spec.basePackage() + "." + spec.module() + ".domain.model.enums"),
                createdFiles);
        writeFile(moduleRoot.resolve("domain/model/enums/" + spec.pascalName() + "ErrorCode.java"),
                renderErrorCode(spec), createdFiles);
        writeFile(moduleRoot.resolve("interfaces/dto/package-info.java"),
                renderNullMarkedPackageInfo(spec.basePackage() + "." + spec.module() + ".interfaces.dto"),
                createdFiles);
        writeFile(moduleRoot.resolve("interfaces/dto/" + spec.pascalName() + "StatusResponse.java"),
                renderStatusDto(spec), createdFiles);
        writeFile(moduleRoot.resolve("infrastructure/config/package-info.java"),
                renderNullMarkedPackageInfo(spec.basePackage() + "." + spec.module() + ".infrastructure.config"),
                createdFiles);
    }

    private void writeResources(ScaffoldSpec spec, Path targetDir, List<Path> createdFiles) throws IOException {
        Path resDir = targetDir.resolve("src/main/resources");
        String serviceKey = spec.name().replace('-', '_');
        writeFile(resDir.resolve("application.yml"), renderApplicationYml(spec), createdFiles);
        writeFile(resDir.resolve("application-local.yml"), renderApplicationLocalYml(spec), createdFiles);
        writeFile(resDir.resolve("application-dev.yml"), renderApplicationDevYml(spec), createdFiles);
        writeFile(resDir.resolve("application-prod.yml"), renderApplicationProdYml(spec), createdFiles);
        writeFile(resDir.resolve("i18n/" + serviceKey + "-messages_zh_CN.properties"),
                "error." + spec.dotName() + ".not_found=" + spec.pascalName() + " 资源不存在\n", createdFiles);
        writeFile(resDir.resolve("i18n/" + serviceKey + "-messages_en.properties"),
                "error." + spec.dotName() + ".not_found=" + spec.pascalName() + " resource not found\n", createdFiles);
        if (spec.features().contains(ScaffoldFeature.JPA)) {
            writeFile(resDir.resolve("db/migration/" + serviceKey + "/V1__init.sql"),
                    renderFlywayInitSql(spec), createdFiles);
        }
    }

    private void writeTestSources(ScaffoldSpec spec, Path targetDir, List<Path> createdFiles) throws IOException {
        Path testRoot = targetDir.resolve("src/test/java").resolve(spec.packagePath());
        writeFile(testRoot.resolve("LayeredArchitectureTest.java"), renderLayeredArchTest(spec), createdFiles);
        writeFile(testRoot.resolve("ModulithArchitectureTest.java"), renderModulithArchTest(spec), createdFiles);
        writeFile(testRoot.resolve("ProfileConfigurationTest.java"), renderProfileConfigTest(spec), createdFiles);
    }

    private void writeReadme(ScaffoldSpec spec, Path targetDir, List<Path> createdFiles) throws IOException {
        writeFile(targetDir.resolve("README.md"), renderServiceReadme(spec), createdFiles);
    }

    private String renderInRepoBuildGradle(ScaffoldSpec spec) {
        StringBuilder sb = new StringBuilder();
        sb.append("plugins {\n")
                .append("    id 'eagle.service-conventions'\n")
                .append("}\n\n")
                .append("dependencies {\n")
                .append("    // 基础核心、鉴权、API 文档、链路追踪与内部 HTTP 客户端。\n")
                .append("    implementation project(':eagle-starter:eagle-common-starter')\n")
                .append("    implementation project(':eagle-starter:eagle-resource-server-starter')\n")
                .append("    implementation project(':eagle-starter:eagle-openapi-starter')\n")
                .append("    implementation project(':eagle-starter:eagle-tracing-starter')\n")
                .append("    implementation project(':eagle-starter:eagle-restclient-starter')\n");
        for (ScaffoldFeature feature : spec.features()) {
            sb.append("    implementation project(':eagle-starter:").append(feature.starterArtifact()).append("')\n");
        }
        sb.append('\n')
                .append("    // Servlet WebMVC 与 OpenAPI UI。\n")
                .append("    implementation 'org.springframework.boot:spring-boot-starter-webmvc'\n")
                .append("    implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui'\n\n")
                .append("    // 通过 Consul 发现服务并从 KV 加载外部配置。\n")
                .append("    implementation 'org.springframework.cloud:spring-cloud-starter-consul-discovery'\n")
                .append("    implementation 'org.springframework.cloud:spring-cloud-starter-consul-config'\n");
        if (spec.features().contains(ScaffoldFeature.REDIS)) {
            sb.append("    implementation 'com.github.ben-manes.caffeine:caffeine'\n");
        }
        if (spec.features().contains(ScaffoldFeature.JPA)) {
            sb.append('\n')
                    .append("    // Flyway 启动时迁移表结构，PostgreSQL 驱动随 JPA Starter 传入。\n")
                    .append("    runtimeOnly 'org.springframework.boot:spring-boot-starter-flyway'\n")
                    .append("    runtimeOnly 'org.flywaydb:flyway-database-postgresql'\n");
        }
        sb.append('\n')
                .append("    // 本地启动加载 .env 配置。\n")
                .append("    runtimeOnly 'me.paulschwarz:spring-dotenv'\n\n")
                .append("    // Spring Modulith 边界声明与架构测试。\n")
                .append("    compileOnly 'org.springframework.modulith:spring-modulith-core'\n")
                .append("    testImplementation 'org.springframework.modulith:spring-modulith-starter-test'\n")
                .append("    testImplementation testFixtures(project(':eagle-starter:eagle-common-starter'))\n")
                .append("}\n");
        return sb.toString();
    }

    private String renderStandaloneSettingsGradle(String projectName) {
        return """
                pluginManagement {
                    repositories {
                        gradlePluginPortal()
                        mavenCentral()
                        mavenLocal()
                        // 企业 Nexus 私服（如需从公司私服拉取 com.eagle.service 与 eagle-bom，请取消注释并填入地址）
                        // maven { url = 'https://nexus.your-domain.com/repository/maven-public/' }
                    }
                }

                dependencyResolutionManagement {
                    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
                    repositories {
                        mavenCentral()
                        mavenLocal()
                        // maven { url = 'https://nexus.your-domain.com/repository/maven-public/' }
                    }
                }

                rootProject.name = '%s'
                """.formatted(projectName);
    }

    private String renderStandaloneBuildGradle(ScaffoldSpec spec) {
        StringBuilder featureDeps = new StringBuilder();
        for (ScaffoldFeature feature : spec.features()) {
            featureDeps.append("    implementation 'com.eagle:").append(feature.starterArtifact()).append("'\n");
        }
        String extraCache = spec.features().contains(ScaffoldFeature.REDIS)
                ? "    implementation 'com.github.ben-manes.caffeine:caffeine'\n"
                : "";
        String extraJpa = spec.features().contains(ScaffoldFeature.JPA)
                ? """
                    runtimeOnly 'org.springframework.boot:spring-boot-starter-flyway'
                    runtimeOnly 'org.flywaydb:flyway-database-postgresql'
                """
                : "";

        return """
                plugins {
                    id 'com.eagle.service' version '%s'
                }

                group = '%s'
                version = '0.1.0-SNAPSHOT'

                dependencies {
                    // 基础核心、鉴权、API 文档、链路追踪与内部 HTTP 客户端（版本由 com.eagle.service 自动对齐 eagle-bom）。
                    implementation 'com.eagle:eagle-common-starter'
                    implementation 'com.eagle:eagle-resource-server-starter'
                    implementation 'com.eagle:eagle-openapi-starter'
                    implementation 'com.eagle:eagle-tracing-starter'
                    implementation 'com.eagle:eagle-restclient-starter'
                %s
                    implementation 'org.springframework.boot:spring-boot-starter-webmvc'
                    implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui'
                    implementation 'org.springframework.cloud:spring-cloud-starter-consul-discovery'
                    implementation 'org.springframework.cloud:spring-cloud-starter-consul-config'
                %s%s
                    runtimeOnly 'me.paulschwarz:spring-dotenv'

                    compileOnly 'org.springframework.modulith:spring-modulith-core'
                    testImplementation 'org.springframework.modulith:spring-modulith-starter-test'
                    testImplementation testFixtures('com.eagle:eagle-common-starter')
                }
                """.formatted(spec.eagleVersion(), spec.group(), featureDeps.toString(), extraCache, extraJpa);
    }

    private String renderRootPackageInfo(ScaffoldSpec spec) {
        return """
                /**
                 * %s 服务应用根包（仅承载 Spring Boot 启动入口与 @Modulithic 声明）。
                 */
                @NullMarked
                package %s;

                import org.jspecify.annotations.NullMarked;
                """.formatted(spec.pascalName(), spec.basePackage());
    }

    private String renderNullMarkedPackageInfo(String pkg) {
        return """
                @NullMarked
                package %s;

                import org.jspecify.annotations.NullMarked;
                """.formatted(pkg);
    }

    private String renderModulePackageInfo(ScaffoldSpec spec) {
        return """
                /**
                 * %s 核心有界上下文。
                 */
                @NullMarked
                @ApplicationModule(
                        displayName = "%s 模块",
                        allowedDependencies = {}
                )
                package %s.%s;

                import org.jspecify.annotations.NullMarked;
                import org.springframework.modulith.ApplicationModule;
                """.formatted(spec.pascalName(), spec.pascalName(), spec.basePackage(), spec.module());
    }

    private String renderApplicationClass(ScaffoldSpec spec) {
        Set<ScaffoldFeature> features = spec.features();
        StringBuilder imports = new StringBuilder();
        StringBuilder annotations = new StringBuilder();
        if (features.contains(ScaffoldFeature.AUDIT_LOG)) {
            imports.append("import com.eagle.audit.config.EnableEagleAuditLogController;\n");
            annotations.append("@EnableEagleAuditLogController\n");
        }
        if (features.contains(ScaffoldFeature.REDIS)) {
            imports.append("import org.springframework.cache.annotation.EnableCaching;\n");
            annotations.append("@EnableCaching\n");
        }
        return """
                package %s;

                %simport org.springframework.boot.SpringApplication;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
                import org.springframework.modulith.Modulithic;

                /**
                 * Eagle %s Service 主入口（Servlet + Java 25 虚拟线程）。
                 */
                @Modulithic(systemName = "Eagle%s")
                @SpringBootApplication
                @ConfigurationPropertiesScan
                %spublic class %s {

                    public static void main(String[] args) {
                        SpringApplication.run(%s.class, args);
                    }
                }
                """.formatted(
                spec.basePackage(), imports.toString(), spec.pascalName(),
                spec.pascalName(), annotations.toString(),
                spec.applicationClassName(), spec.applicationClassName());
    }

    private String renderErrorCode(ScaffoldSpec spec) {
        String enumName = spec.pascalName() + "ErrorCode";
        String constName = spec.upperSnakeName() + "_NOT_FOUND";
        return """
                package %s.%s.domain.model.enums;

                import com.eagle.common.exception.ErrorCode;

                /**
                 * %s 业务域错误码（号段起点：%d）。
                 */
                public enum %s implements ErrorCode {

                    %s(%d, "error.%s.not_found", "%s 资源不存在");

                    private final ErrorCode.Meta meta;

                    %s(int code, String messageKey, String defaultMessage) {
                        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
                    }

                    @Override
                    public ErrorCode.Meta meta() {
                        return meta;
                    }
                }
                """.formatted(
                spec.basePackage(), spec.module(), spec.pascalName(), spec.errorCodeBase(),
                enumName, constName, spec.errorCodeBase(), spec.dotName(), spec.pascalName(),
                enumName);
    }

    private String renderStatusDto(ScaffoldSpec spec) {
        return """
                package %s.%s.interfaces.dto;

                /**
                 * 服务状态响应 DTO 示例（遵循 interfaces.dto record 规范）。
                 *
                 * @param service 服务名
                 * @param status  状态标识
                 */
                public record %sStatusResponse(String service, String status) {
                }
                """.formatted(spec.basePackage(), spec.module(), spec.pascalName());
    }

    private String renderApplicationYml(ScaffoldSpec spec) {
        String serviceKey = spec.name().replace('-', '_');
        StringBuilder sb = new StringBuilder();
        sb.append("""
                server:
                  port: ${SERVER_PORT:%d}
                  shutdown: graceful
                  forward-headers-strategy: framework

                spring:
                  application:
                    name: %s
                  profiles:
                    active: ${SPRING_PROFILES_ACTIVE:dev}
                  lifecycle:
                    timeout-per-shutdown-phase: 30s
                  threads:
                    virtual:
                      enabled: ${VIRTUAL_THREADS_ENABLED:true}
                  messages:
                    basename: messages,i18n/%s-messages
                  config:
                    import: "optional:consul:"
                  cloud:
                    consul:
                      host: ${CONSUL_HOST:localhost}
                      port: ${CONSUL_PORT:8500}
                      config:
                        enabled: ${CONSUL_CONFIG_ENABLED:true}
                        format: YAML
                        prefixes: config
                        default-context: application
                        profile-separator: ','
                        data-key: data
                        acl-token: ${CONSUL_TOKEN:}
                        watch:
                          enabled: false
                      discovery:
                        acl-token: ${CONSUL_TOKEN:}
                        enabled: ${CONSUL_DISCOVERY_ENABLED:true}
                        register: true
                        prefer-ip-address: true
                        ip-address: ${CONSUL_INSTANCE_IP:${spring.cloud.client.ip-address}}
                        service-name: ${spring.application.name}
                        instance-id: ${spring.application.name}-${random.value}
                        health-check-path: /actuator/health
                        health-check-interval: 10s
                        health-check-critical-timeout: 30s
                        metadata:
                          spring-doc: %s
                          spring-doc-name: %s Service
                          gray: ${EAGLE_GRAY_TAG:}
                  security:
                    oauth2:
                      resourceserver:
                        jwt:
                          jwk-set-uri: ${EAGLE_OAUTH_JWK_SET_URI:http://localhost:9090/oauth2/jwks}
                """.formatted(spec.port(), spec.name(), serviceKey, spec.name(), spec.pascalName()));

        if (spec.features().contains(ScaffoldFeature.JPA)) {
            sb.append("""
                      datasource:
                        driver-class-name: org.postgresql.Driver
                        url: jdbc:postgresql://${DB_HOST:localhost}:${DB_PORT:5432}/${DB_NAME:%s}
                        username: ${DB_USERNAME:postgres}
                        password: ${DB_PASSWORD:}
                        hikari:
                          pool-name: Eagle%sHikariPool
                          connection-timeout: 30000
                          maximum-pool-size: ${DB_POOL_MAX:20}
                          minimum-idle: ${DB_POOL_MIN:5}
                      jpa:
                        database-platform: org.hibernate.dialect.PostgreSQLDialect
                        show-sql: false
                        open-in-view: false
                        hibernate:
                          ddl-auto: validate
                      flyway:
                        locations:
                          - classpath:db/migration/%s
                    """.formatted(spec.dbName(), spec.pascalName(), serviceKey));
            if (spec.features().contains(ScaffoldFeature.AUDIT_LOG)) {
                sb.append("      - classpath:db/audit/postgresql\n");
            }
            if (spec.features().contains(ScaffoldFeature.OUTBOX)) {
                sb.append("      - classpath:db/outbox/postgresql\n");
            }
        }
        if (spec.features().contains(ScaffoldFeature.REDIS)) {
            sb.append("""
                      cache:
                        type: redis
                        redis:
                          time-to-live: 30m
                          key-prefix: "eagle:%s:"
                          cache-null-values: true
                          use-key-prefix: true
                      data:
                        redis:
                          host: ${REDIS_HOST:127.0.0.1}
                          port: ${REDIS_PORT:6379}
                          password: ${REDIS_PASSWORD:}
                          database: ${REDIS_DATABASE:0}
                    """.formatted(spec.name()));
        }
        if (spec.features().contains(ScaffoldFeature.AMQP)) {
            sb.append("""
                      rabbitmq:
                        host: ${RABBITMQ_HOST:localhost}
                        port: ${RABBITMQ_PORT:5672}
                        username: ${RABBITMQ_USERNAME:guest}
                        password: ${RABBITMQ_PASSWORD:guest}
                        virtual-host: ${RABBITMQ_VHOST:/}
                        publisher-confirm-type: correlated
                        publisher-returns: true
                    """);
        }

        sb.append("""

                eagle:
                  resource-server:
                    permit-paths:
                      - /actuator/health/**
                  # 多租户总开关（默认关闭；开启后将基于 JWT tenant_id 与 Hibernate @TenantId 隔离数据）：
                  # tenant:
                  #   enabled: ${EAGLE_TENANT_ENABLED:false}
                  #   default-tenant-id: ${EAGLE_TENANT_DEFAULT_ID:0}
                  #   header-name: ${EAGLE_TENANT_HEADER_NAME:X-Tenant-Id}
                  async:
                    concurrency-limit: ${EAGLE_ASYNC_CONCURRENCY_LIMIT:128}
                """);
        if (spec.features().contains(ScaffoldFeature.REDIS) && !spec.basePackage().startsWith("com.eagle.")) {
            sb.append("""
                      redis:
                        extra-allowed-type-prefixes:
                          - %s.
                    """.formatted(spec.basePackage()));
        }
        if (spec.features().contains(ScaffoldFeature.AMQP)) {
            sb.append("""
                      amqp:
                        consumer-group: %s_consumer
                        exchange-prefix: ${RABBITMQ_EXCHANGE_PREFIX:dev_}
                    """.formatted(spec.name().replace('-', '_')));
        }
        sb.append("""

                management:
                  endpoints:
                    web:
                      exposure:
                        include: health,info,metrics,prometheus
                      base-path: /actuator
                  endpoint:
                    health:
                      show-details: never
                      show-components: never
                      probes:
                        enabled: true

                springdoc:
                  api-docs:
                    enabled: true
                    path: /v3/api-docs
                  swagger-ui:
                    enabled: true
                    path: /swagger-ui.html
                    csrf:
                      enabled: true
                    doc-expansion: none
                    persist-authorization: true

                logging:
                  level:
                    root: INFO
                    com.eagle: INFO
                """);
        return sb.toString();
    }

    private String renderApplicationLocalYml(ScaffoldSpec spec) {
        StringBuilder sb = new StringBuilder("""
                spring:
                  cloud:
                    consul:
                      enabled: ${CONSUL_CONFIG_ENABLED:false}
                      config:
                        enabled: ${CONSUL_CONFIG_ENABLED:false}
                      discovery:
                        enabled: false
                        catalog-services-watch:
                          enabled: false
                      service-registry:
                        auto-registration:
                          enabled: false
                """);
        if (spec.features().contains(ScaffoldFeature.AMQP)) {
            sb.append("""

                    eagle:
                      amqp:
                        consumer-group: ${LOCAL_AMQP_CONSUMER_GROUP:%s_consumer_local}
                    """.formatted(spec.name().replace('-', '_')));
        }
        sb.append("""

                management:
                  endpoints:
                    web:
                      exposure:
                        include: health,info,metrics,loggers,env,beans,mappings,prometheus
                  endpoint:
                    health:
                      show-details: always
                      show-components: always
                  info:
                    env:
                      enabled: true

                logging:
                  level:
                    com.eagle: DEBUG
                """);
        return sb.toString();
    }

    private String renderApplicationDevYml(ScaffoldSpec spec) {
        return """
                management:
                  endpoints:
                    web:
                      exposure:
                        include: health,info,metrics,loggers,env,beans,mappings,prometheus
                  endpoint:
                    health:
                      show-details: always
                      show-components: always
                  info:
                    env:
                      enabled: true

                logging:
                  level:
                    com.eagle: DEBUG
                """;
    }

    private String renderApplicationProdYml(ScaffoldSpec spec) {
        StringBuilder sb = new StringBuilder("""
                spring:
                  cloud:
                    consul:
                      discovery:
                        instance-id: ${spring.application.name}-${spring.cloud.consul.discovery.ip-address}-${server.port}
                        query-passing: true
                        health-check-path: /actuator/health/readiness
                """);
        if (spec.features().contains(ScaffoldFeature.JPA)) {
            sb.append("""
                      datasource:
                        hikari:
                          connection-timeout: 5000
                          leak-detection-threshold: 60000

                    """);
        }
        sb.append("""
                springdoc:
                  api-docs:
                    enabled: false
                  swagger-ui:
                    enabled: false

                management:
                  endpoint:
                    health:
                      probes:
                        enabled: true
                      group:
                        readiness:
                          include: %s
                  server:
                    port: ${MANAGEMENT_PORT:%d}
                  endpoints:
                    web:
                      exposure:
                        include: health,info,prometheus

                logging:
                  structured:
                    format:
                      console: ${EAGLE_LOG_FORMAT:ecs}
                    ecs:
                      service:
                        name: ${spring.application.name}
                  level:
                    root: WARN
                    com.eagle: INFO
                    org.springframework: WARN
                    org.springframework.security: WARN

                eagle:
                  resource-server:
                    token-blacklist:
                      fail-open: false
                  tracing:
                    sampling-probability: ${EAGLE_TRACING_SAMPLING_PROBABILITY:0.1}
                    otlp:
                      endpoint: ${EAGLE_TRACING_OTLP_ENDPOINT:}
                """.formatted(readinessGroup(spec), spec.mgmtPort()));
        return sb.toString();
    }

    private static String readinessGroup(ScaffoldSpec spec) {
        return spec.features().contains(ScaffoldFeature.JPA) ? "readinessState,db,redis" : "readinessState,redis";
    }

    private String renderFlywayInitSql(ScaffoldSpec spec) {
        return """
                -- Eagle %s Service initial schema baseline
                -- 后续实体结构变更请按 V{YYYYMMDDHHMM}__{description}.sql 新增迁移脚本。
                -- 若新增表需按租户隔离（继承 TenantBaseAggregateRoot / TenantAuditableEntity / TenantBaseEntity），
                -- 请添加 `tenant_id varchar(64) not null default '0'` 列并以 tenant_id 作为联合唯一/高频查询索引前导列。
                """.formatted(spec.pascalName());
    }

    private String renderLayeredArchTest(ScaffoldSpec spec) {
        return """
                package %s;

                import com.eagle.common.arch.AbstractLayeredArchitectureTest;
                import org.junit.jupiter.api.DisplayName;

                /**
                 * DDD 分层与工程约束验证（ArchUnit）。
                 */
                @DisplayName("DDD 分层约束验证")
                class LayeredArchitectureTest extends AbstractLayeredArchitectureTest {

                    LayeredArchitectureTest() {
                        super("%s");
                    }
                }
                """.formatted(spec.basePackage(), spec.basePackage());
    }

    private String renderModulithArchTest(ScaffoldSpec spec) {
        return """
                package %s;

                import org.junit.jupiter.api.DisplayName;
                import org.junit.jupiter.api.Test;
                import org.springframework.modulith.core.ApplicationModules;

                import java.util.List;

                import static org.junit.jupiter.api.Assertions.assertEquals;
                import static org.junit.jupiter.api.Assertions.assertTrue;

                /**
                 * Spring Modulith 模块边界验证。
                 */
                @DisplayName("Modulith 模块边界验证")
                class ModulithArchitectureTest {

                    private static final ApplicationModules MODULES =
                            ApplicationModules.of(%s.class);

                    @Test
                    @DisplayName("模块结构合法，无循环依赖与非法跨模块访问")
                    void verifiesModularStructure() {
                        MODULES.verify();
                    }

                    @Test
                    @DisplayName("初始识别出唯一核心模块 %s")
                    void shouldRecognizePrimaryModule() {
                        List<String> moduleNames = MODULES.stream()
                                .map(module -> module.getIdentifier().toString())
                                .toList();
                        assertTrue(moduleNames.contains("%s"), "未识别出模块 %s，实际: " + moduleNames);
                        assertEquals(1, moduleNames.size());
                    }
                }
                """.formatted(
                spec.basePackage(), spec.applicationClassName(),
                spec.module(), spec.module(), spec.module());
    }

    private String renderProfileConfigTest(ScaffoldSpec spec) {
        String jpaAssertions = spec.features().contains(ScaffoldFeature.JPA)
                ? """
                                assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
                        """
                : "";
        return """
                package %s;

                import org.junit.jupiter.api.DisplayName;
                import org.junit.jupiter.api.Test;
                import org.springframework.boot.autoconfigure.AutoConfigurations;
                import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
                import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
                import org.springframework.boot.test.context.runner.ApplicationContextRunner;
                import org.springframework.core.env.Environment;

                import java.util.function.Consumer;

                import static org.assertj.core.api.Assertions.assertThat;

                /**
                 * profile 配置基线回归测试。
                 */
                @DisplayName("profile 配置文件")
                class ProfileConfigurationTest {

                    @Test
                    @DisplayName("生产撤权要求共享缓存，撤销及故障拒绝，恢复后仅有效令牌通过")
                    void shouldRejectRevokedTokensWhenRedisUnavailable() {
                        var redis = org.mockito.Mockito.mock(org.springframework.data.redis.core.StringRedisTemplate.class);
                        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
                                .header("alg", "RS256").jti("sample").build();
                        var runner = new ApplicationContextRunner()
                                .withInitializer(new ConfigDataApplicationContextInitializer())
                                .withPropertyValues("spring.profiles.active=prod", "spring.cloud.consul.config.enabled=false")
                                .withConfiguration(AutoConfigurations.of(
                                        com.eagle.resource.server.config.TokenBlacklistAutoConfiguration.class))
                                .withBean("jwtDecoder", org.springframework.security.oauth2.jwt.JwtDecoder.class,
                                        () -> ignored -> jwt);
                        runner.run(context -> {
                            assertThat(context).hasNotFailed();
                            var decoder = context.getBean(org.springframework.security.oauth2.jwt.JwtDecoder.class);
                            org.assertj.core.api.Assertions.assertThatThrownBy(() -> decoder.decode("fixture"))
                                    .isInstanceOf(org.springframework.security.oauth2.jwt.BadJwtException.class);
                        });
                        runner.withBean(org.springframework.data.redis.core.StringRedisTemplate.class, () -> redis)
                                .run(context -> {
                                    assertThat(context).hasNotFailed();
                                    var decoder = context.getBean(org.springframework.security.oauth2.jwt.JwtDecoder.class);
                                    org.mockito.Mockito.when(redis.hasKey("token:blacklist:sample"))
                                            .thenReturn(true).thenThrow(new IllegalStateException("offline"))
                                            .thenReturn(false).thenReturn(true);
                                    for (int i = 0; i < 2; i++) {
                                        org.assertj.core.api.Assertions.assertThatThrownBy(() -> decoder.decode("fixture"))
                                                .isInstanceOf(org.springframework.security.oauth2.jwt.BadJwtException.class);
                                    }
                                    assertThat(decoder.decode("fixture")).isSameAs(jwt);
                                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> decoder.decode("fixture"))
                                            .isInstanceOf(org.springframework.security.oauth2.jwt.BadJwtException.class);
                                });
                    }

                    @Test
                    @DisplayName("生产服务发现探测 readiness，Redis 故障摘流并可恢复")
                    void shouldReflectRedisAvailabilityWhenReadinessIsProbed() {
                        withProfile("prod", env -> {
                            assertThat(env.getProperty("spring.cloud.consul.discovery.instance-id"))
                                    .isEqualTo(env.getProperty("spring.application.name") + "-192.0.2.7-8181");
                            assertThat(env.getProperty("spring.cloud.consul.discovery.health-check-path"))
                                    .isEqualTo("/actuator/health/readiness");
                            assertThat(env.getProperty("spring.cloud.consul.discovery.query-passing")).isEqualTo("true");
                            assertThat(env.getProperty("management.endpoint.health.group.readiness.include"))
                                    .isEqualTo("%s");
                        });
                        var factory = org.mockito.Mockito.mock(org.springframework.data.redis.connection.RedisConnectionFactory.class);
                        var connection = org.mockito.Mockito.mock(org.springframework.data.redis.connection.RedisConnection.class);
                        var server = org.mockito.Mockito.mock(org.springframework.data.redis.connection.RedisServerCommands.class);
                        org.mockito.Mockito.when(connection.serverCommands()).thenReturn(server);
                        org.mockito.Mockito.when(server.info()).thenReturn(new java.util.Properties());
                        org.mockito.Mockito.when(factory.getConnection()).thenReturn(connection)
                                .thenThrow(new IllegalStateException("offline")).thenReturn(connection);
                        var indicator = new org.springframework.boot.data.redis.health.DataRedisHealthIndicator(factory);
                        assertThat(indicator.health().getStatus().getCode()).isEqualTo("UP");
                        assertThat(indicator.health().getStatus().getCode()).isEqualTo("DOWN");
                        assertThat(indicator.health().getStatus().getCode()).isEqualTo("UP");
                    }

                    private void withProfile(String profile, Consumer<Environment> assertions) {
                        new ApplicationContextRunner()
                                .withInitializer(new ConfigDataApplicationContextInitializer())
                                .withConfiguration(AutoConfigurations.of())
                                .withPropertyValues(
                                        "spring.profiles.active=" + profile,
                                        "CONSUL_INSTANCE_IP=192.0.2.7", "server.port=8181",
                                        "spring.cloud.consul.config.enabled=false")
                                .run(context -> {
                                    assertThat(context).hasNotFailed();
                                    assertions.accept(((AssertableApplicationContext) context).getEnvironment());
                                });
                    }

                    @Test
                    @DisplayName("local 关闭服务发现且保持单端口")
                    void localDisablesDiscovery() {
                        withProfile("local", env -> {
                            assertThat(env.getProperty("spring.cloud.consul.discovery.enabled")).isEqualTo("false");
                            assertThat(env.getProperty("management.server.port")).isNull();
                        });
                    }

                    @Test
                    @DisplayName("dev 保留调试端点且保持单端口")
                    void devExposesDebugEndpoints() {
                        withProfile("dev", env -> {
                            assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                                    .contains("loggers", "env", "mappings");
                            assertThat(env.getProperty("management.server.port")).isNull();
                        });
                    }

                    @Test
                    @DisplayName("prod 关闭 Swagger、隔离管理端口并启用 ECS 结构化日志")
                    void prodHardensSecurityAndObservability() {
                        withProfile("prod", env -> {
                            assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
                            assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                                    .isEqualTo("health,info,prometheus");
                            assertThat(env.getProperty("management.server.port")).isEqualTo("%d");
                            assertThat(env.getProperty("logging.structured.format.console")).isEqualTo("ecs");
                            assertThat(env.getProperty("eagle.tracing.sampling-probability")).isEqualTo("0.1");
                %s        });
                    }
                }
                """.formatted(spec.basePackage(), readinessGroup(spec), spec.mgmtPort(), jpaAssertions);
    }

    private String renderServiceReadme(ScaffoldSpec spec) {
        return """
                # %s

                由 Eagle Cloud 微服务脚手架生成的服务（模式：`%s`，业务端口：`%d`，隔离管理端口：`%d`）。

                ## 本地运行

                ```bash
                ./gradlew bootRun --args='--spring.profiles.active=local'
                ```

                ## 测试与门禁

                ```bash
                ./gradlew checkstyleMain test
                ```

                ## 接入清单

                %s
                """.formatted(
                spec.serviceArtifactName(), spec.mode().cliValue(),
                spec.port(), spec.mgmtPort(), buildIntegrationChecklist(spec));
    }

    private String buildIntegrationChecklist(ScaffoldSpec spec) {
        StringBuilder sb = new StringBuilder();
        if (spec.mode() == ScaffoldMode.IN_REPO) {
            sb.append("1. 在根 `settings.gradle` 加入模块：\n")
                    .append("   ```groovy\n")
                    .append("   include 'eagle-services:").append(spec.serviceArtifactName()).append("'\n")
                    .append("   ```\n\n");
        }
        sb.append("2. 在 `eagle-gateway-service/src/main/resources/application.yml` 注册路由（放在兜底路由前）：\n")
                .append("   ```yaml\n")
                .append("   - id: ").append(spec.name()).append("-service\n")
                .append("     uri: lb://").append(spec.name()).append("\n")
                .append("     predicates:\n")
                .append("       - Path=/").append(spec.name()).append("/**\n")
                .append("     filters:\n")
                .append("       - StripPrefix=1\n")
                .append("       - name: CircuitBreaker\n")
                .append("         args:\n")
                .append("           id: ").append(spec.name()).append("-cb\n")
                .append("           fallbackPath: /fallback/").append(spec.name()).append("\n")
                .append("       - name: Retry\n")
                .append("         args:\n")
                .append("           retries: 2\n")
                .append("           series: SERVER_ERROR\n")
                .append("           methods: GET\n")
                .append("   ```\n\n");
        sb.append("3. 在 `eagle-services/observability/prometheus/prometheus.yml` 增加 Prometheus 抓取任务：\n")
                .append("   ```yaml\n")
                .append("   - job_name: 'eagle-").append(spec.name()).append("'\n")
                .append("     metrics_path: '/actuator/prometheus'\n")
                .append("     static_configs:\n")
                .append("       - targets: ['").append(spec.name()).append(":").append(spec.mgmtPort()).append("']\n")
                .append("         labels:\n")
                .append("           service: '").append(spec.name()).append("'\n")
                .append("   ```\n\n");
        sb.append("prod 注册使用服务名、可路由的 CONSUL_INSTANCE_IP 与业务端口。同址重启复用 ID，并发副本必须使用不同地址或端口。\n");
        sb.append("4. Consul KV 配置路径：`config/").append(spec.name()).append(",<profile>/data`\n");
        if (spec.features().contains(ScaffoldFeature.JPA)) {
            sb.append("\n5. PostgreSQL 初始化建库：\n")
                    .append("   ```sql\n")
                    .append("   CREATE DATABASE ").append(spec.dbName()).append(";\n")
                    .append("   ```\n");
        }
        return sb.toString();
    }

    private void writeAgentGuidance(ScaffoldSpec spec, Path targetDir, List<Path> createdFiles) throws IOException {
        if (spec.mode() != ScaffoldMode.STANDALONE) {
            return;
        }
        writeFile(targetDir.resolve("AGENTS.md"), renderStandaloneAgentsMd(spec), createdFiles);
        copyDirectoryIfExists(
                repoRoot.resolve(".agents/skills/eagle-cloud"),
                targetDir.resolve(".agents/skills/eagle-cloud"),
                createdFiles);
    }

    private String renderStandaloneAgentsMd(ScaffoldSpec spec) {
        String featureSummary = spec.features().isEmpty()
                ? "none（仅核心底座）"
                : spec.features().stream()
                        .map(ScaffoldFeature::cliName)
                        .sorted()
                        .collect(Collectors.joining(", "));
        String flywayRule = spec.features().contains(ScaffoldFeature.JPA)
                ? "- **数据库迁移**：默认 `ddl-auto: validate`，新增或修改 `@Entity` 须同步新增 `src/main/resources/db/migration/"
                        + spec.name().replace('-', '_') + "/` Flyway 脚本。\n"
                : "";

        return """
                # %s 项目规则

                本服务基于 **Eagle Cloud 底座**（`com.eagle.service` Gradle 插件 + `com.eagle:eagle-bom:%s`）构建。默认使用**简体中文**沟通（代码、命令、路径与技术专有名词保留英文）。

                ## 服务基线

                - **主包与模块**：根包 `%s`，核心模块 `%s`
                - **端口**：业务端口 `%d`，隔离管理端口 `%d`
                - **已启用特性**：%s
                - **技术栈**：Java 25（未开启 `--enable-preview`）、Spring Boot 4.2.x、Spring Modulith 2.2.x、Hibernate 7.4.x、Jackson 3（`tools.jackson.*`，注解仍 `com.fasterxml.jackson.annotation.*`）

                ## 硬性约束

                - **先求证再编码**：禁止凭 Boot 3 / Jackson 2 记忆编造 API；运行模型为纯 Servlet + Java 25 虚拟线程（禁用 WebFlux / Reactor），注册配置用 Consul，MQ 用 RabbitMQ。
                - **DDD 分层与 Modulith**：保持 `interfaces -> application -> domain <- infrastructure`，跨模块通过 Port / 领域事件 / `@NamedInterface` 协作。
                - **多租户隔离规范**：底座通过 `eagle.tenant.enabled`（默认 `false`）统一控制开关；需要租户隔离的持久化实体须继承 `TenantBaseAggregateRoot` / `TenantAuditableEntity` / `TenantBaseEntity`（平台全局表继续用 `BaseAggregateRoot` / `AuditableEntity`），并在 `TenantContextHolder` 与异步 `@Async` 传播语义下运行。
                - **接口、DTO 与异常**：`interfaces.dto` 顶层使用 `record`；直接返回业务数据（无 `ApiResult`）；错误码实现 `ErrorCode` 并使用对应 `AppException`（资源不存在用 `toNotFoundException()`）。
                - **工程门禁**：生产包声明 `@NullMarked`（NullAway）；JPA 实体禁 `@Data`/`@Builder`；**所有生产 Java `interface` 及其公开/包级方法必须编写中文 Javadoc**（`checkstyleMain` 强制校验）；默认测试离线可运行，领域模型分支覆盖率 ≥ 60%%。
                - **双模式安全链**：若新增自定义 `SecurityFilterChain`，须标注 `@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)` 避免单体聚合冲突；公开路径统一配置在 `eagle.resource-server.permit-paths`。
                %s
                ## 按需读取 Skill

                本仓库自带 Eagle Cloud 底座开发 Skill：`.agents/skills/eagle-cloud/SKILL.md`。开发或修改底座相关能力时，先读 `.agents/skills/eagle-cloud/references/conventions.md`，再按路由表只加载本次需要的 `references/*.md`（不要一次性全量加载）。

                ## 验证命令

                ```bash
                ./gradlew checkstyleMain test
                ./gradlew build jacocoTestCoverageVerification
                ```

                ## Git

                - 每完成一个功能模块或独立任务并通过上述验证验收后，自动检查 `git status -s`、仅暂存本次任务相关文件并执行本地 `git commit`（带 scope 的 Conventional Commits），不自动 `git push`，不混入用户原有无关改动或敏感文件。
                """.formatted(
                spec.serviceArtifactName(),
                spec.eagleVersion(),
                spec.basePackage(),
                spec.module(),
                spec.port(),
                spec.mgmtPort(),
                featureSummary,
                flywayRule);
    }

    private void copyDirectoryIfExists(Path srcDir, Path dstDir, List<Path> createdFiles) throws IOException {
        if (!Files.isDirectory(srcDir)) {
            return;
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(srcDir)) {
            files = walk.filter(Files::isRegularFile)
                    .filter(path -> !".DS_Store".equals(path.getFileName().toString()))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        }
        for (Path file : files) {
            copyFile(file, dstDir.resolve(srcDir.relativize(file)), createdFiles);
        }
    }

    private void copyIfExists(Path src, Path dst, boolean executable, List<Path> createdFiles) throws IOException {
        if (Files.exists(src)) {
            copyFile(src, dst, createdFiles);
            if (executable) {
                dst.toFile().setExecutable(true);
            }
        }
    }

    private void copyFile(Path src, Path dst, List<Path> createdFiles) throws IOException {
        Path parent = dst.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
        createdFiles.add(dst);
    }

    private void writeFile(Path dst, String content, List<Path> createdFiles) throws IOException {
        Path parent = dst.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(dst, content, StandardCharsets.UTF_8);
        createdFiles.add(dst);
    }

    /**
     * 生成结果摘要。
     */
    public record GenerateResult(Path targetDir, List<Path> files, String integrationChecklist) {
    }
}
