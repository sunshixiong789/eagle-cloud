package com.eagle.openapi.contract;

import com.eagle.common.exception.ErrorCode;
import com.eagle.common.exception.codes.CommonErrorCode;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OpenAPI 契约增强与离线导出支撑")
class OpenApiContractSupportTest {

    @NullMarked
    record SampleNullMarkedRecord(
            Long id,
            String username,
            @Nullable String email,
            boolean active
    ) {
    }

    @NullMarked
    record SampleUpdateRequest(
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED)
            String name,
            String nickname,
            int sortOrder
    ) {
    }

    @Test
    @DisplayName("JSpecifyRecordModelConverter 对 Request DTO 仅以约束或基本类型推导 required")
    void shouldKeepUnannotatedRequestFieldsOptional() {
        ObjectSchema defined = new ObjectSchema();
        defined.addProperty("name", new StringSchema());
        defined.addProperty("nickname", new StringSchema());
        defined.addProperty("sortOrder", new IntegerSchema());

        ModelConverter stubNext = (type, context, chain) -> {
            context.defineModel("SampleUpdateRequest", defined);
            return new Schema<>().$ref("#/components/schemas/SampleUpdateRequest");
        };

        JSpecifyRecordModelConverter converter = new JSpecifyRecordModelConverter();
        ModelConverterContextImpl context = new ModelConverterContextImpl(List.of(converter, stubNext));
        context.resolve(new AnnotatedType(SampleUpdateRequest.class));

        Schema<?> model = context.getDefinedModels().get("SampleUpdateRequest");
        assertThat(model.getRequired()).containsExactlyInAnyOrder("name", "sortOrder");
    }

    @Test
    @DisplayName("JSpecifyRecordModelConverter 为 @NullMarked record 自动推导 required 与 nullable")
    void shouldApplyNullabilityToNullMarkedRecordSchema() {
        ObjectSchema defined = new ObjectSchema();
        defined.addProperty("id", new IntegerSchema());
        defined.addProperty("username", new StringSchema());
        defined.addProperty("email", new StringSchema());
        defined.addProperty("active", new BooleanSchema());

        ModelConverter stubNext = (type, context, chain) -> {
            context.defineModel("SampleNullMarkedRecord", defined);
            return new Schema<>().$ref("#/components/schemas/SampleNullMarkedRecord");
        };

        JSpecifyRecordModelConverter converter = new JSpecifyRecordModelConverter();
        ModelConverterContextImpl context = new ModelConverterContextImpl(List.of(converter, stubNext));
        Schema<?> resolved = context.resolve(new AnnotatedType(SampleNullMarkedRecord.class));

        assertThat(resolved).isNotNull();
        Schema<?> model = context.getDefinedModels().get("SampleNullMarkedRecord");
        assertThat(model.getRequired()).containsExactlyInAnyOrder("id", "username", "active");
        assertThat(model.getProperties().get("email").getNullable()).isTrue();
        assertThat(model.getProperties().get("email").getTypes()).contains("string", "null");
        assertThat(model.getProperties().get("username").getNullable()).isNull();
    }

    @Test
    @DisplayName("OpenApiContractNormalizer 递归按字典序规范化对象键与 required 数组")
    void shouldNormalizeJsonKeysAndRequiredDeterministically() {
        String raw = """
                {
                  "paths": {"/b": {}, "/a": {}},
                  "components": {
                    "schemas": {
                      "User": {
                        "required": ["username", "id"],
                        "properties": {"username": {"type": "string"}, "id": {"type": "integer"}}
                      }
                    }
                  },
                  "openapi": "3.0.1"
                }
                """;

        String normalized = OpenApiContractNormalizer.normalize(raw);

        assertThat(normalized.indexOf("\"components\"")).isLessThan(normalized.indexOf("\"openapi\""));
        assertThat(normalized.indexOf("\"openapi\"")).isLessThan(normalized.indexOf("\"paths\""));
        assertThat(normalized.indexOf("\"/a\"")).isLessThan(normalized.indexOf("\"/b\""));
        assertThat(normalized.indexOf("\"id\"")).isLessThan(normalized.indexOf("\"username\""));
        assertThat(normalized).endsWith("\n");
    }

    @Test
    @DisplayName("ErrorCodeContractExporter 可扫描公共错误码并拦截重复号段冲突")
    void shouldScanErrorCodesAndRejectDuplicates() {
        List<ErrorCodeContractExporter.ErrorCodeEntry> scanned =
                ErrorCodeContractExporter.scan("com.eagle.common.exception.codes");
        assertThat(scanned).isNotEmpty();
        assertThat(scanned).extracting(ErrorCodeContractExporter.ErrorCodeEntry::code).isSorted();

        String json = ErrorCodeContractExporter.toJson(scanned);
        assertThat(json).contains("\"version\" : \"1.0\"", String.valueOf(CommonErrorCode.values()[0].getCode()));

        assertThatThrownBy(() -> ErrorCodeContractExporter.collectFromEnums(
                List.of(DuplicateCodeA.class, DuplicateCodeB.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("99901");
    }

    enum DuplicateCodeA implements ErrorCode {
        FIRST(99901, "error.dup.first", "重复一");
        private final Meta meta;
        DuplicateCodeA(int code, String key, String msg) {
            this.meta = new Meta(code, key, msg);
        }
        @Override
        public Meta meta() {
            return meta;
        }
    }

    enum DuplicateCodeB implements ErrorCode {
        SECOND(99901, "error.dup.second", "重复二");
        private final Meta meta;
        DuplicateCodeB(int code, String key, String msg) {
            this.meta = new Meta(code, key, msg);
        }
        @Override
        public Meta meta() {
            return meta;
        }
    }
}
