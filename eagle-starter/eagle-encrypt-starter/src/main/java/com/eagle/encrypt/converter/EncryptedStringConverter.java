package com.eagle.encrypt.converter;

import com.eagle.encrypt.properties.EncryptProperties;
import com.eagle.encrypt.service.EncryptionService;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * JPA 字段级加密转换器。
 *
 * <p>在 JPA 实体字段上加 {@code @Convert} 注解即可自动加解密：
 * <pre>
 * &#64;Convert(converter = EncryptedStringConverter.class)
 * &#64;Column(name = "mobile")
 * private String mobile;
 * </pre>
 *
 * <p>未配置 {@code eagle.encrypt.secret-key} / {@code eagle.encrypt.keys} 时，默认拒绝静默明文落库并抛出异常；
 * 仅当显式开启 {@code eagle.encrypt.allow-plaintext-fallback=true} 时才原样返回字符串。
 *
 * @author eagle
 */
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    @Autowired(required = false)
    private @Nullable EncryptionService encryptionService;

    @Autowired(required = false)
    private @Nullable EncryptProperties encryptProperties;

    public EncryptedStringConverter() {
    }

    public EncryptedStringConverter(
            @Nullable EncryptionService encryptionService,
            @Nullable EncryptProperties encryptProperties) {
        this.encryptionService = encryptionService;
        this.encryptProperties = encryptProperties;
    }

    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable String attribute) {
        if (attribute == null) {
            return null;
        }
        if (encryptionService == null) {
            if (isPlaintextFallbackAllowed()) {
                return attribute;
            }
            throw missingKeyException();
        }
        return encryptionService.encrypt(attribute);
    }

    @Override
    public @Nullable String convertToEntityAttribute(@Nullable String dbData) {
        if (dbData == null) {
            return null;
        }
        if (encryptionService == null) {
            if (isPlaintextFallbackAllowed()) {
                return dbData;
            }
            throw missingKeyException();
        }
        return encryptionService.decrypt(dbData);
    }

    private boolean isPlaintextFallbackAllowed() {
        return encryptProperties != null && encryptProperties.isAllowPlaintextFallback();
    }

    private static IllegalStateException missingKeyException() {
        return new IllegalStateException(
                "敏感字段禁止静默明文落库：未配置 eagle.encrypt.secret-key / eagle.encrypt.keys"
                        + "（开发环境如需透明降级请显式设置 eagle.encrypt.allow-plaintext-fallback=true）");
    }
}
