package com.eagle.encrypt.service;

/**
 * 字段级加解密服务接口。
 *
 * @author eagle
 */
public interface EncryptionService {

    /**
     * 加密明文字符串。
     *
     * @param plaintext 明文
     * @return Base64 编码的密文
     */
    String encrypt(String plaintext);

    /**
     * 解密密文字符串。
     *
     * @param ciphertext Base64 编码的密文
     * @return 明文
     */
    String decrypt(String ciphertext);
}
