package com.eagle.system.contract;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code eagle-system-service} 对外 OpenAPI 与错误码离线契约漂移门禁测试。
 *
 * <p>变更 Controller、DTO 或 {@code ErrorCode} 后，执行
 * {@code ./gradlew updateOpenApiContracts} 同步契约快照。
 */
@DisplayName("OpenAPI 与错误码离线契约（system-service）")
class OpenApiContractSnapshotTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    @Test
    @DisplayName("system.openapi.json 与已提交的离线 OpenAPI 契约快照一致且剔除 /internal/**")
    void shouldMatchCommittedOpenApiSnapshot() throws Exception {
        String actualJson = OpenApiContractExporter.exportOpenApiJson();
        JsonNode actual = MAPPER.readTree(actualJson);

        assertThat(actual.path("paths").properties())
                .as("对外 OpenAPI 不得暴露 /internal/** 内部路径")
                .noneMatch(entry -> entry.getKey().startsWith("/internal"));
        assertThat(actual.path("paths").has("/users/me")).isTrue();
        assertThat(actual.path("paths").has("/api/files")).isTrue();

        try (var stream = getClass().getResourceAsStream("/openapi-contracts/" + OpenApiContractExporter.OPENAPI_FILE)) {
            assertThat(stream)
                    .as("缺少已提交的 %s，请执行 ./gradlew updateOpenApiContracts 生成", OpenApiContractExporter.OPENAPI_FILE)
                    .isNotNull();
            String expectedJson = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(actualJson)
                    .as("检测到 system OpenAPI 契约漂移，请执行 ./gradlew updateOpenApiContracts 更新快照")
                    .isEqualTo(expectedJson);
        }
    }

    @Test
    @DisplayName("system-error-codes.json 与已提交的错误码契约快照一致")
    void shouldMatchCommittedErrorCodesSnapshot() throws Exception {
        String actualJson = OpenApiContractExporter.exportErrorCodesJson();
        try (var stream = getClass().getResourceAsStream("/openapi-contracts/" + OpenApiContractExporter.ERROR_CODES_FILE)) {
            assertThat(stream)
                    .as("缺少已提交的 %s，请执行 ./gradlew updateOpenApiContracts 生成", OpenApiContractExporter.ERROR_CODES_FILE)
                    .isNotNull();
            String expectedJson = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(actualJson)
                    .as("检测到 system ErrorCode 契约漂移，请执行 ./gradlew updateOpenApiContracts 更新快照")
                    .isEqualTo(expectedJson);
        }
    }
}
