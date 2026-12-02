package com.eagle.auth.core.domain.service;

/** Apple refresh token 的字段级加解密端口。 */
public interface AppleCredentialCipher {

    /**
     * 加密 Apple refresh token 明文。
     *
     * @param plaintext refresh token 明文
     * @return 加密后的密文；未启用加密服务时抛出 {@code DomainException}
     */
    String encrypt(String plaintext);

    /**
     * 解密 Apple refresh token 密文。
     *
     * @param ciphertext refresh token 密文
     * @return 解密后的明文；未启用加密服务时抛出 {@code DomainException}
     */
    String decrypt(String ciphertext);
}
