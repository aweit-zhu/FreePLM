package com.freeplm.access;

import com.freeplm.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
class Passwords {

    /** 排除容易混淆的字元，方便管理員轉告。 */
    private static final String ALPHABET = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int TEMPORARY_LENGTH = 14;
    private static final int MIN_LENGTH = 8;
    /** BCrypt 只使用前 72 個位元組，超過時拒絕，避免使用者誤以為後段有效。 */
    private static final int MAX_BYTES = 72;

    private final PasswordEncoder encoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash = encoder.encode(temporary());

    String temporary() {
        StringBuilder text = new StringBuilder(TEMPORARY_LENGTH);
        for (int i = 0; i < TEMPORARY_LENGTH; i++) {
            text.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return text.toString();
    }

    String hash(String password) {
        return encoder.encode(password);
    }

    /** hash 為空時仍執行一次比對，避免由回應時間判斷帳號是否存在。 */
    boolean matches(String password, String hash) {
        boolean matched = encoder.matches(password, hash == null ? dummyHash : hash);
        return hash != null && matched;
    }

    void validate(String field, String password) {
        if (password.length() < MIN_LENGTH || password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw ApiException.invalid(field, "password_length", "密碼至少 8 個字元，且不可超過 72 個位元組");
        }
    }
}
