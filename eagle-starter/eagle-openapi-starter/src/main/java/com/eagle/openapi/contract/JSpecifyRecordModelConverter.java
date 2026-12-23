package com.eagle.openapi.contract;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.media.Schema;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 将 Java {@code record} 上的 JSpecify {@code @NullMarked} / {@code @Nullable} 语义同步到 OpenAPI Schema。
 *
 * <p>在 {@code @NullMarked} 包或类下：
 * <ul>
 *   <li>标注 {@code @Nullable} 的 record 字段会标记 {@code nullable: true}，且不自动加入 {@code required}</li>
 *   <li>未标注 {@code @Nullable} 的非空字段（以及所有基本类型字段）自动加入 {@code required}，避免前端生成大面积伪可选类型</li>
 * </ul>
 *
 * @author eagle
 */
public class JSpecifyRecordModelConverter implements ModelConverter {

    private static final Set<String> REQUIRED_CONSTRAINT_NAMES = Set.of("NotNull", "NotBlank", "NotEmpty");

    @Override
    public @Nullable Schema<?> resolve(AnnotatedType type,
                                       ModelConverterContext context,
                                       Iterator<ModelConverter> chain) {
        Schema<?> schema = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
        if (schema == null) {
            return null;
        }

        Class<?> rawClass = extractRawClass(type.getType());
        if (rawClass == null || !rawClass.isRecord()) {
            return schema;
        }

        boolean nullMarked = isNullMarked(rawClass);
        Schema<?> target = resolveTargetSchema(schema, context);
        if (target == null || target.getProperties() == null || target.getProperties().isEmpty()) {
            return schema;
        }

        applyRecordNullability(rawClass, nullMarked, target);
        return schema;
    }

    @SuppressWarnings("rawtypes")
    private void applyRecordNullability(Class<?> recordClass, boolean nullMarked, Schema<?> target) {
        Map<String, Schema> properties = target.getProperties();
        if (properties == null) {
            return;
        }

        Set<String> required = new LinkedHashSet<>();
        if (target.getRequired() != null) {
            required.addAll(target.getRequired());
        }

        boolean requestDto = isRequestDto(recordClass);
        for (RecordComponent component : recordClass.getRecordComponents()) {
            String name = component.getName();
            Schema<?> propertySchema = properties.get(name);
            if (propertySchema == null) {
                continue;
            }

            boolean primitive = component.getType().isPrimitive();
            boolean nullable = !primitive && isNullable(recordClass, component);
            boolean hasExplicitRequired = hasRequiredConstraint(recordClass, component)
                    || hasExplicitSchemaRequired(recordClass, component);

            if (nullable) {
                markSchemaNullable(propertySchema);
                if (!hasExplicitRequired) {
                    required.remove(name);
                }
            } else if (requestDto) {
                // 请求 DTO 仅以基本类型、Bean Validation 非空约束或 @Schema(requiredMode=REQUIRED) 判定必填，
                // 避免把未标 @Nullable 的可选查询/更新字段误判为客户端必填。
                if (primitive || hasExplicitRequired) {
                    required.add(name);
                }
            } else if (primitive || nullMarked || hasExplicitRequired) {
                required.add(name);
            }
        }

        if (!required.isEmpty()) {
            List<String> orderedRequired = new ArrayList<>(required);
            target.setRequired(orderedRequired);
        }
    }

    private void markSchemaNullable(Schema<?> propertySchema) {
        propertySchema.setNullable(true);
        String ref = propertySchema.get$ref();
        if (ref != null && !ref.isBlank()) {
            Schema<?> refSchema = new Schema<>().$ref(ref);
            Schema<?> nullSchema = new Schema<>().types(Set.of("null"));
            propertySchema.set$ref(null);
            propertySchema.setAnyOf(List.of(refSchema, nullSchema));
            return;
        }
        if (propertySchema.getTypes() != null && !propertySchema.getTypes().isEmpty()) {
            propertySchema.addType("null");
        } else if (propertySchema.getType() != null && !propertySchema.getType().isBlank()) {
            String existingType = propertySchema.getType();
            propertySchema.setType(null);
            propertySchema.addType(existingType);
            propertySchema.addType("null");
        }
    }

    @SuppressWarnings("rawtypes")
    private @Nullable Schema<?> resolveTargetSchema(Schema<?> schema, ModelConverterContext context) {
        if (schema.getProperties() != null && !schema.getProperties().isEmpty()) {
            return schema;
        }
        String ref = schema.get$ref();
        if (ref == null || !ref.startsWith("#/components/schemas/")) {
            return null;
        }
        String modelName = ref.substring("#/components/schemas/".length());
        Map<String, Schema> defined = context.getDefinedModels();
        return defined != null ? defined.get(modelName) : null;
    }

    private @Nullable Class<?> extractRawClass(@Nullable Type type) {
        if (type instanceof Class<?> clazz) {
            return clazz;
        }
        if (type != null) {
            // 兼容 Swagger Core / Jackson JavaType（含 com.fasterxml 与 tools.jackson）
            try {
                var method = type.getClass().getMethod("getRawClass");
                Object raw = method.invoke(type);
                if (raw instanceof Class<?> clazz) {
                    return clazz;
                }
            } catch (ReflectiveOperationException ignored) {
                return null;
            }
        }
        return null;
    }

    private boolean isNullMarked(Class<?> clazz) {
        if (clazz.isAnnotationPresent(NullMarked.class)) {
            return true;
        }
        Package pkg = clazz.getPackage();
        return pkg != null && pkg.isAnnotationPresent(NullMarked.class);
    }

    private boolean isNullable(Class<?> recordClass, RecordComponent component) {
        if (hasAnnotationSimpleName(component.getAnnotatedType().getAnnotations(), "Nullable")
                || hasAnnotationSimpleName(component.getAnnotations(), "Nullable")) {
            return true;
        }
        try {
            Field field = recordClass.getDeclaredField(component.getName());
            return hasAnnotationSimpleName(field.getAnnotatedType().getAnnotations(), "Nullable")
                    || hasAnnotationSimpleName(field.getAnnotations(), "Nullable");
        } catch (NoSuchFieldException ignored) {
            return false;
        }
    }

    private boolean isRequestDto(Class<?> recordClass) {
        String simpleName = recordClass.getSimpleName();
        String pkgName = recordClass.getPackageName();
        return simpleName.endsWith("Request")
                || pkgName.endsWith(".request")
                || pkgName.contains(".request.");
    }

    private boolean hasExplicitSchemaRequired(Class<?> recordClass, RecordComponent component) {
        io.swagger.v3.oas.annotations.media.Schema schemaAnn =
                component.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
        if (schemaAnn == null) {
            try {
                schemaAnn = recordClass.getDeclaredField(component.getName())
                        .getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
            } catch (NoSuchFieldException ignored) {
                schemaAnn = null;
            }
        }
        return schemaAnn != null
                && schemaAnn.requiredMode() == io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;
    }

    private boolean hasRequiredConstraint(Class<?> recordClass, RecordComponent component) {
        if (hasAnyAnnotationSimpleName(component.getAnnotations(), REQUIRED_CONSTRAINT_NAMES)) {
            return true;
        }
        try {
            Field field = recordClass.getDeclaredField(component.getName());
            return hasAnyAnnotationSimpleName(field.getAnnotations(), REQUIRED_CONSTRAINT_NAMES);
        } catch (NoSuchFieldException ignored) {
            return false;
        }
    }

    private boolean hasAnnotationSimpleName(Annotation[] annotations, String simpleName) {
        for (Annotation annotation : annotations) {
            if (annotation.annotationType().getSimpleName().equals(simpleName)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasAnyAnnotationSimpleName(Annotation[] annotations, Set<String> simpleNames) {
        for (Annotation annotation : annotations) {
            if (simpleNames.contains(annotation.annotationType().getSimpleName())) {
                return true;
            }
        }
        return false;
    }
}
