package com.eagle.common.i18n;

import com.eagle.common.exception.ErrorCode;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.exception.codes.DataErrorCode;
import com.eagle.common.exception.codes.ExternalErrorCode;
import com.eagle.common.exception.codes.FileErrorCode;
import com.eagle.common.exception.codes.LockErrorCode;
import com.eagle.common.exception.codes.OperationErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 公共 starter 国际化资源文件与通用错误码唯一性校验。
 */
@DisplayName("eagle-common-starter i18n 与错误码校验")
class I18nMessagesSyncTest {

    @Test
    @DisplayName("messages_zh_CN 与 messages_en 的 key 集合必须完全一致")
    void shouldKeepBilingualMessageKeysInSync() throws IOException {
        Path zhPath = Paths.get("src/main/resources/messages_zh_CN.properties");
        Path enPath = Paths.get("src/main/resources/messages_en.properties");

        assertThat(zhPath).exists();
        assertThat(enPath).exists();

        Set<String> zhKeys = loadKeys(zhPath);
        Set<String> enKeys = loadKeys(enPath);

        assertThat(enKeys).containsExactlyInAnyOrderElementsOf(zhKeys);
    }

    @Test
    @DisplayName("公共 ErrorCode 枚举数字码必须全局唯一")
    void shouldHaveUniqueErrorCodesAcrossCommonEnums() {
        List<Class<? extends ErrorCode>> enums = List.of(
                CommonErrorCode.class,
                DataErrorCode.class,
                OperationErrorCode.class,
                FileErrorCode.class,
                ExternalErrorCode.class,
                LockErrorCode.class
        );

        Map<Integer, List<String>> codeOwners = new LinkedHashMap<>();
        for (Class<? extends ErrorCode> enumClass : enums) {
            ErrorCode[] constants = enumClass.getEnumConstants();
            assertThat(constants).isNotNull();
            for (ErrorCode constant : constants) {
                codeOwners.computeIfAbsent(constant.getCode(), k -> new ArrayList<>())
                        .add(enumClass.getSimpleName() + "." + ((Enum<?>) constant).name());
            }
        }

        List<String> duplicates = codeOwners.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .map(e -> e.getKey() + " -> " + String.join(", ", e.getValue()))
                .toList();

        assertThat(duplicates).isEmpty();
    }

    private static Set<String> loadKeys(Path path) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return props.stringPropertyNames().stream().collect(Collectors.toCollection(TreeSet::new));
    }
}
