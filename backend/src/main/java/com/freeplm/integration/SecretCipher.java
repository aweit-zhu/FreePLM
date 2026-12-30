package com.freeplm.integration;

import com.freeplm.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** 以部署環境提供的主金鑰加密外部程式的簽章金鑰（AES-256-GCM）。 */
@Component
class SecretCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final ProgramProperties properties;
    private final SecureRandom random = new SecureRandom();

    SecretCipher(ProgramProperties properties) {
        this.properties = properties;
    }

    String encrypt(String secret) {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, iv).doFinal(secret.getBytes(StandardCharsets.UTF_8));
            byte[] result = Arrays.copyOf(iv, IV_BYTES + encrypted.length);
            System.arraycopy(encrypted, 0, result, IV_BYTES, encrypted.length);
            return Base64.getEncoder().encodeToString(result);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("無法加密金鑰", e);
        }
    }

    String decrypt(String text) {
        byte[] data = Base64.getDecoder().decode(text);
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(data, IV_BYTES)).doFinal(data, IV_BYTES, data.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("無法讀取外部程式的金鑰，主金鑰可能已更換", e);
        }
    }

    private Cipher cipher(int mode, byte[] iv) throws GeneralSecurityException {
        if (!properties.hasSecretKey()) {
            throw ApiException.conflict("secret_key_missing", "部署環境尚未設定 FREEPLM_SECRET_KEY，不能使用外部程式");
        }
        byte[] key = MessageDigest.getInstance("SHA-256").digest(properties.secretKey().getBytes(StandardCharsets.UTF_8));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        return cipher;
    }
}
