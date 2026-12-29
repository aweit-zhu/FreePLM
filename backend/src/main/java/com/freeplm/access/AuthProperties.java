package com.freeplm.access;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("freeplm.auth")
record AuthProperties(String jwtSecret, Duration tokenLifetime, boolean cookieSecure, int maxFailures,
        Duration lockDuration) {

    AuthProperties {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("FREEPLM_JWT_SECRET 至少需要 32 個位元組");
        }
    }
}
