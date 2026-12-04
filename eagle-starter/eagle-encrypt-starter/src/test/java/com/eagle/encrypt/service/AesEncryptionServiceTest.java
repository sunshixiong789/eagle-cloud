package com.eagle.encrypt.service;

import com.eagle.encrypt.converter.EncryptedStringConverter;
import com.eagle.encrypt.properties.EncryptProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("AesEncryptionService 与 EncryptedStringConverter")
class AesEncryptionServiceTest {

    @Test
    @DisplayName("单密钥加密产出 enc:gcm:v1: 格式、随机 IV 且可篡改检测")
    void shouldEncryptAndDetectTamperingWithGcm() {
        EncryptProperties props = new EncryptProperties();
        props.setSecretKey("unit-test-secret-key");
        AesEncryptionService service = new AesEncryptionService(props);

        String c1 = service.encrypt("13800138000");
        String c2 = service.encrypt("13800138000");

        assertThat(c1).startsWith("enc:gcm:v1:");
        assertThat(c1).isNotEqualTo(c2);
        assertThat(service.decrypt(c1)).isEqualTo("13800138000");

        String prefix = "enc:gcm:v1:";
        byte[] payload = Base64.getDecoder().decode(c1.substring(prefix.length()));
        payload[payload.length - 1] ^= 1;
        String tampered = prefix + Base64.getEncoder().encodeToString(payload);
        assertThatThrownBy(() -> service.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(AEADBadTagException.class);
    }

    @Test
    @DisplayName("多版本密钥轮换：写入用 activeKeyId，历史版本密文仍可解密")
    void shouldSupportMultiKeyRotation() {
        EncryptProperties v1Props = new EncryptProperties();
        v1Props.setActiveKeyId("v1");
        v1Props.setKeys(Map.of("v1", "key-secret-v1"));
        AesEncryptionService v1Service = new AesEncryptionService(v1Props);
        String oldCipher = v1Service.encrypt("310101199001011234");

        EncryptProperties v2Props = new EncryptProperties();
        v2Props.setActiveKeyId("v2");
        v2Props.setKeys(Map.of("v1", "key-secret-v1", "v2", "key-secret-v2"));
        AesEncryptionService v2Service = new AesEncryptionService(v2Props);

        String newCipher = v2Service.encrypt("310101199001011234");
        assertThat(newCipher).startsWith("enc:gcm:v2:");
        assertThat(v2Service.decrypt(newCipher)).isEqualTo("310101199001011234");
        assertThat(v2Service.decrypt(oldCipher)).isEqualTo("310101199001011234");
    }

    @Test
    @DisplayName("兼容解密升级前的 AES/CBC/PKCS5Padding 存量密文")
    void shouldDecryptLegacyCbcCiphertext() throws Exception {
        String rawSecret = "legacy-secret-key";
        byte[] keyBytes = MessageDigest.getInstance("SHA-256")
                .digest(rawSecret.getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[16];
        for (int i = 0; i < iv.length; i++) {
            iv[i] = (byte) (i + 1);
        }
        Cipher cbc = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cbc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
        byte[] encrypted = cbc.doFinal("13900001111".getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        String legacyCiphertext = Base64.getEncoder().encodeToString(combined);

        EncryptProperties props = new EncryptProperties();
        props.setActiveKeyId("v2");
        props.setKeys(Map.of("v1", rawSecret, "v2", "newer-key"));
        AesEncryptionService service = new AesEncryptionService(props);

        assertThat(service.decrypt(legacyCiphertext)).isEqualTo("13900001111");
    }

    @Test
    @DisplayName("未配置密钥时 Converter 默认拒绝静默明文落库，开启 allowPlaintextFallback 后才透传")
    void shouldFailFastWithoutKeyUnlessFallbackEnabled() {
        EncryptedStringConverter strictConverter = new EncryptedStringConverter(null, new EncryptProperties());
        assertThat(strictConverter.convertToDatabaseColumn(null)).isNull();
        assertThat(strictConverter.convertToEntityAttribute(null)).isNull();
        assertThatThrownBy(() -> strictConverter.convertToDatabaseColumn("13800138000"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-plaintext-fallback");
        assertThatThrownBy(() -> strictConverter.convertToEntityAttribute("13800138000"))
                .isInstanceOf(IllegalStateException.class);

        EncryptProperties fallbackProps = new EncryptProperties();
        fallbackProps.setAllowPlaintextFallback(true);
        EncryptedStringConverter devConverter = new EncryptedStringConverter(null, fallbackProps);
        assertThat(devConverter.convertToDatabaseColumn("13800138000")).isEqualTo("13800138000");
        assertThat(devConverter.convertToEntityAttribute("13800138000")).isEqualTo("13800138000");
    }

    @Test
    @DisplayName("校验非法密钥配置、未知版本密文与损坏密文抛出明确异常")
    void shouldRejectInvalidKeyConfigAndMalformedCiphertext() {
        EncryptProperties missingActive = new EncryptProperties();
        assertThatThrownBy(() -> new AesEncryptionService(missingActive))
                .isInstanceOf(IllegalStateException.class);

        EncryptProperties colonActive = new EncryptProperties();
        colonActive.setActiveKeyId("v1:bad");
        colonActive.setSecretKey("secret");
        assertThatThrownBy(() -> new AesEncryptionService(colonActive))
                .isInstanceOf(IllegalStateException.class);

        EncryptProperties validProps = new EncryptProperties();
        validProps.setSecretKey("valid-secret");
        AesEncryptionService service = new AesEncryptionService(validProps);
        assertThatThrownBy(() -> service.decrypt("enc:gcm:v9:AAAA")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.decrypt("enc:gcm:badformat")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.decrypt("not-base64!!!")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.decrypt("AAAA")).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "'enc:gcm::AAAA', 非法 GCM 密文格式",
            "'enc:gcm:v1:', 非法 GCM 密文格式",
            "'enc:gcm:v1:AAAA', 密文长度不足",
            "'enc:gcm:v1:%%%!', 字段解密失败"
    })
    @DisplayName("按格式、长度和编码错误拒绝无法解密的 GCM 数据")
    void shouldReportSpecificFailureWhenGcmEnvelopeIsInvalid(String ciphertext, String message) {
        EncryptProperties properties = new EncryptProperties();
        properties.setSecretKey("fixture-key");
        AesEncryptionService service = new AesEncryptionService(properties);

        assertThatThrownBy(() -> service.decrypt(ciphertext))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(message);
    }

    @Test
    @DisplayName("密钥环与单密钥配置同时存在时，优先使用规范化后的密钥环版本")
    void shouldPrioritizeKeyRingWhenBothKeySourcesAreConfigured() {
        EncryptProperties properties = new EncryptProperties();
        properties.setActiveKeyId(" v1 ");
        properties.setKeys(Map.of(" v1 ", "fixture-ring-key", "unused", " "));
        properties.setSecretKey("fixture-single-key");
        AesEncryptionService service = new AesEncryptionService(properties);

        EncryptProperties ringOnly = new EncryptProperties();
        ringOnly.setKeys(Map.of("v1", "fixture-ring-key"));
        String plaintext = "配置 🧪";
        String ciphertext = service.encrypt(plaintext);

        assertThat(ciphertext).startsWith("enc:gcm:v1:");
        assertThat(new AesEncryptionService(ringOnly).decrypt(ciphertext)).isEqualTo(plaintext);
    }

    @Test
    @DisplayName("无属性注入时转换器仍拒绝读写非空明文")
    void shouldFailClosedWhenConverterHasNoSpringDependencies() {
        var converter = new EncryptedStringConverter();

        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThatThrownBy(() -> converter.convertToDatabaseColumn("sample"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置");
        assertThatThrownBy(() -> converter.convertToEntityAttribute("sample"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置");
    }
}
