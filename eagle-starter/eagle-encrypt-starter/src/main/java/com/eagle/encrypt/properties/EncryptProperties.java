package com.eagle.encrypt.properties;

import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 字段级加密配置属性。
 *
 * <p>密钥必须通过环境变量注入，<strong>禁止写入配置文件或代码</strong>：
 * <pre>
 * EAGLE_ENCRYPT_SECRET_KEY=your-32-chars-secret-key
 * </pre>
 *
 * <p>多版本密钥轮换配置示例：
 * <pre>
 * eagle:
 *   encrypt:
 *     active-key-id: v2
 *     keys:
 *       v1: ${EAGLE_ENCRYPT_KEY_V1:}
 *       v2: ${EAGLE_ENCRYPT_KEY_V2}
 * </pre>
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.encrypt")
public class EncryptProperties {

    /**
     * 单密钥模式下的默认密钥原值（经 SHA-256 派生为 32 字节密钥）。
     * 必须通过环境变量 {@code EAGLE_ENCRYPT_SECRET_KEY} 注入，禁止硬编码。
     */
    private @Nullable String secretKey;

    /**
     * 当前写入加密时使用的密钥版本 ID（默认 {@code v1}），会随密文前缀 {@code enc:gcm:<keyId>:} 落库。
     */
    private String activeKeyId = "v1";

    /**
     * 多版本密钥环（{@code keyId -> secret}），用于平滑密钥轮换。
     * 读取时会按密文前缀自动匹配历史密钥，写入始终使用 {@link #activeKeyId}。
     */
    private Map<String, String> keys = new LinkedHashMap<>();

    /**
     * 未配置任何加密密钥时，是否允许 {@code EncryptedStringConverter} 原样明文透传（默认 {@code false}）。
     *
     * <p>默认拒绝静默明文落库，避免生产环境漏配密钥环境变量时造成敏感数据裸奔；
     * 仅本地开发或显式需要渐进迁移时才开启为 {@code true}。
     */
    private boolean allowPlaintextFallback = false;

    /**
     * 判断是否配置了至少一个非空白密钥（单密钥 {@link #secretKey} 或密钥环 {@link #keys}）。
     *
     * @return {@code true} 表示已配置可用密钥
     */
    public boolean hasAnyKey() {
        if (StringUtils.hasText(secretKey)) {
            return true;
        }
        return keys.values().stream().anyMatch(StringUtils::hasText);
    }
}
