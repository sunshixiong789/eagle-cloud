package com.eagle.encrypt.service;

import com.eagle.encrypt.properties.EncryptProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 基于 AES-256-GCM 的字段级加密实现，支持多版本密钥轮换并兼容历史 CBC 密文解密。
 *
 * <p>新写入密文格式：{@code enc:gcm:<keyId>:<Base64(IV[12 bytes] + CipherText + AuthTag[16 bytes])>}；
 * 历史 {@code Base64(IV[16 bytes] + AES/CBC/PKCS5Padding)} 密文在解密时会自动回退解析。
 *
 * @author eagle
 */
@Slf4j
public class AesEncryptionService implements EncryptionService {

    private static final String GCM_PREFIX = "enc:gcm:";
    private static final String GCM_ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final String LEGACY_CBC_ALGORITHM = "AES/CBC/PKCS5Padding";
    private static final int LEGACY_CBC_IV_LENGTH = 16;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final String activeKeyId;
    private final byte[] activeKeyBytes;
    private final Map<String, byte[]> keyRing;

    public AesEncryptionService(EncryptProperties properties) {
        String resolvedActiveKeyId = properties.getActiveKeyId();
        if (!StringUtils.hasText(resolvedActiveKeyId) || resolvedActiveKeyId.contains(":")) {
            throw new IllegalStateException("eagle.encrypt.active-key-id 必须非空且不能包含 ':'");
        }
        this.activeKeyId = resolvedActiveKeyId.trim();

        Map<String, byte[]> builtRing = new LinkedHashMap<>();
        properties.getKeys().forEach((id, secret) -> {
            if (StringUtils.hasText(id) && StringUtils.hasText(secret)) {
                String normalizedId = id.trim();
                if (normalizedId.contains(":")) {
                    throw new IllegalStateException("eagle.encrypt.keys 的 keyId 不能包含 ':' : " + normalizedId);
                }
                builtRing.put(normalizedId, deriveKey(secret));
            }
        });
        String singleSecret = properties.getSecretKey();
        if (StringUtils.hasText(singleSecret)) {
            builtRing.putIfAbsent(this.activeKeyId, deriveKey(singleSecret));
        }

        byte[] activeBytes = builtRing.get(this.activeKeyId);
        if (activeBytes == null) {
            throw new IllegalStateException(
                    "eagle.encrypt 激活密钥 '" + this.activeKeyId
                            + "' 未配置，请注入 EAGLE_ENCRYPT_SECRET_KEY 或在 eagle.encrypt.keys 中提供");
        }
        this.activeKeyBytes = activeBytes;
        this.keyRing = Collections.unmodifiableMap(builtRing);
    }

    private static byte[] deriveKey(String secretKey) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return sha256.digest(secretKey.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("密钥派生失败", e);
        }
    }

    private static byte[] generateIv(int length) {
        byte[] iv = new byte[length];
        SECURE_RANDOM.nextBytes(iv);
        return iv;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = new byte[a.length + b.length];
        System.arraycopy(a, 0, result, 0, a.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }

    @Override
    public String encrypt(String plaintext) {
        try {
            byte[] iv = generateIv(GCM_IV_LENGTH);
            Cipher cipher = Cipher.getInstance(GCM_ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(activeKeyBytes, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, iv));

            byte[] cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            String encoded = Base64.getEncoder().encodeToString(concat(iv, cipherText));
            return GCM_PREFIX + activeKeyId + ":" + encoded;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("字段加密失败", e);
        }
    }

    @Override
    public String decrypt(String ciphertext) {
        if (ciphertext.startsWith(GCM_PREFIX)) {
            return decryptGcm(ciphertext);
        }
        return decryptLegacyCbc(ciphertext);
    }

    private String decryptGcm(String ciphertext) {
        String rest = ciphertext.substring(GCM_PREFIX.length());
        int separatorIndex = rest.indexOf(':');
        if (separatorIndex <= 0 || separatorIndex == rest.length() - 1) {
            throw new IllegalStateException("非法 GCM 密文格式");
        }
        String keyId = rest.substring(0, separatorIndex);
        String payloadBase64 = rest.substring(separatorIndex + 1);
        byte[] keyBytes = keyRing.get(keyId);
        if (keyBytes == null) {
            throw new IllegalStateException("未找到对应版本的解密密钥: " + keyId);
        }
        try {
            byte[] combined = Base64.getDecoder().decode(payloadBase64);
            if (combined.length <= GCM_IV_LENGTH) {
                throw new IllegalStateException("密文长度不足");
            }
            byte[] iv = Arrays.copyOfRange(combined, 0, GCM_IV_LENGTH);
            byte[] encrypted = Arrays.copyOfRange(combined, GCM_IV_LENGTH, combined.length);

            Cipher cipher = Cipher.getInstance(GCM_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(keyBytes, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("字段解密失败", e);
        }
    }

    private String decryptLegacyCbc(String ciphertext) {
        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(ciphertext);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("字段解密失败", e);
        }
        if (combined.length <= LEGACY_CBC_IV_LENGTH) {
            throw new IllegalStateException("字段解密失败");
        }
        byte[] iv = Arrays.copyOfRange(combined, 0, LEGACY_CBC_IV_LENGTH);
        byte[] encrypted = Arrays.copyOfRange(combined, LEGACY_CBC_IV_LENGTH, combined.length);

        GeneralSecurityException lastError = null;
        try {
            return decryptCbcWithKey(activeKeyBytes, iv, encrypted);
        } catch (GeneralSecurityException e) {
            lastError = e;
        }
        for (Map.Entry<String, byte[]> entry : keyRing.entrySet()) {
            if (entry.getKey().equals(activeKeyId)) {
                continue;
            }
            try {
                return decryptCbcWithKey(entry.getValue(), iv, encrypted);
            } catch (GeneralSecurityException e) {
                lastError = e;
            }
        }
        throw new IllegalStateException("字段解密失败", lastError);
    }

    private static String decryptCbcWithKey(byte[] keyBytes, byte[] iv, byte[] encrypted)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(LEGACY_CBC_ALGORITHM);
        cipher.init(Cipher.DECRYPT_MODE,
                new SecretKeySpec(keyBytes, "AES"),
                new IvParameterSpec(iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }
}
