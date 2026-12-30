package com.freeplm.integration;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("freeplm.program")
public record ProgramProperties(List<String> allowedHosts, String secretKey, Duration pollInterval, Duration retryDelay) {

    public ProgramProperties {
        allowedHosts = allowedHosts == null ? List.of()
                : allowedHosts.stream().map(h -> h.strip().toLowerCase(java.util.Locale.ROOT)).filter(h -> !h.isEmpty()).toList();
        if (secretKey != null && !secretKey.isEmpty() && secretKey.length() < 32) {
            throw new IllegalArgumentException("FREEPLM_SECRET_KEY 至少需要 32 個字元");
        }
    }

    boolean hasSecretKey() {
        return secretKey != null && !secretKey.isEmpty();
    }
}
