package com.eagle.openapi.contract;

import com.eagle.common.exception.ErrorCode;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 离线 {@link ErrorCode} 错误码契约导出器。
 *
 * <p>扫描类路径下所有实现 {@link ErrorCode} 的枚举类，按错误码升序导出确定性 JSON 契约，
 * 同时校验是否存在跨枚举的重复错误码号段冲突。
 *
 * @author eagle
 */
public final class ErrorCodeContractExporter {

    private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    private ErrorCodeContractExporter() {
    }

    /**
     * 单条错误码契约条目。
     *
     * @param code           数字错误码
     * @param name           枚举常量名
     * @param domain         所属业务域或模块标识
     * @param enumClass      枚举全限定类名
     * @param messageKey     i18n 资源键
     * @param defaultMessage 中文默认降级文案
     */
    public record ErrorCodeEntry(
            int code,
            String name,
            String domain,
            String enumClass,
            String messageKey,
            String defaultMessage
    ) {
    }

    /**
     * 完整错误码契约文档。
     *
     * @param version 契约格式版本号
     * @param codes   按数字错误码升序排列的错误码清单
     */
    public record ErrorCodeCatalog(String version, List<ErrorCodeEntry> codes) {
    }

    /**
     * 扫描指定包路径下所有实现 {@link ErrorCode} 的枚举常量。
     *
     * @param basePackages 扫描根包，如 {@code "com.eagle"}
     * @return 按错误码升序排列的契约条目列表
     */
    public static List<ErrorCodeEntry> scan(String... basePackages) {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(ErrorCode.class));

        List<Class<?>> enumClasses = new ArrayList<>();
        for (String basePackage : basePackages) {
            for (BeanDefinition candidate : scanner.findCandidateComponents(basePackage)) {
                String className = candidate.getBeanClassName();
                if (className == null) {
                    continue;
                }
                Class<?> loaded = loadClass(className);
                if (loaded.isEnum() && ErrorCode.class.isAssignableFrom(loaded) && !enumClasses.contains(loaded)) {
                    enumClasses.add(loaded);
                }
            }
        }
        return collectFromEnums(enumClasses);
    }

    /**
     * 从指定枚举类集合中提取错误码契约条目并检查号段冲突。
     *
     * @param enumClasses 实现 {@link ErrorCode} 的枚举类集合
     * @return 按错误码升序排列的契约条目列表
     */
    public static List<ErrorCodeEntry> collectFromEnums(List<Class<?>> enumClasses) {
        Map<Integer, ErrorCodeEntry> byCode = new LinkedHashMap<>();
        List<Class<?>> sortedClasses = enumClasses.stream()
                .sorted(Comparator.comparing(Class::getName))
                .toList();

        for (Class<?> enumClass : sortedClasses) {
            Object[] constants = enumClass.getEnumConstants();
            if (constants == null) {
                continue;
            }
            for (Object constant : constants) {
                if (!(constant instanceof ErrorCode errorCode)) {
                    continue;
                }
                Enum<?> enumValue = (Enum<?>) constant;
                ErrorCodeEntry entry = new ErrorCodeEntry(
                        errorCode.getCode(),
                        enumValue.name(),
                        deriveDomain(enumClass, errorCode.getMessageKey()),
                        enumClass.getName(),
                        errorCode.getMessageKey(),
                        errorCode.getDefaultMessage()
                );
                ErrorCodeEntry existing = byCode.putIfAbsent(entry.code(), entry);
                if (existing != null) {
                    throw new IllegalStateException(String.format(
                            Locale.ROOT,
                            "重复的 ErrorCode %d：%s.%s 与 %s.%s 冲突",
                            entry.code(), existing.enumClass(), existing.name(), entry.enumClass(), entry.name()));
                }
            }
        }

        return byCode.values().stream()
                .sorted(Comparator.comparingInt(ErrorCodeEntry::code))
                .toList();
    }

    /**
     * 将错误码清单序列化为确定性 JSON 字符串（带尾部换行）。
     *
     * @param entries 错误码清单
     * @return JSON 字符串
     */
    public static String toJson(List<ErrorCodeEntry> entries) {
        List<ErrorCodeEntry> sorted = entries.stream()
                .sorted(Comparator.comparingInt(ErrorCodeEntry::code))
                .toList();
        return MAPPER.writerWithDefaultPrettyPrinter()
                .writeValueAsString(new ErrorCodeCatalog("1.0", sorted)) + "\n";
    }

    private static Class<?> loadClass(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("无法加载 ErrorCode 枚举类: " + className, ex);
        }
    }

    private static String deriveDomain(Class<?> enumClass, String messageKey) {
        if (messageKey != null && messageKey.startsWith("error.")) {
            String[] parts = messageKey.split("\\.");
            if (parts.length >= 2 && !parts[1].isBlank()) {
                return parts[1];
            }
        }
        String simple = enumClass.getSimpleName();
        if (simple.endsWith("ErrorCode") && simple.length() > "ErrorCode".length()) {
            return simple.substring(0, simple.length() - "ErrorCode".length()).toLowerCase(Locale.ROOT);
        }
        return simple.toLowerCase(Locale.ROOT);
    }
}
