package com.freeplm.access;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

/** 發給與驗證 JWT。內容只有使用者、權杖 id、權杖版本與期限，不放角色或權限。 */
@Service
class TokenService {

    record Token(long userId, UUID tokenId, int tokenVersion, Instant expiresAt) {
    }

    private static final String VERSION_CLAIM = "ver";

    private final Clock clock;
    private final Duration lifetime;
    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    TokenService(AuthProperties properties, Clock clock) {
        this.clock = clock;
        this.lifetime = properties.tokenLifetime();
        SecretKey key = new SecretKeySpec(properties.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ZERO);
        expiry.setClock(clock);
        this.decoder.setJwtValidator(expiry);
    }

    String issue(long userId, int tokenVersion) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId))
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plus(lifetime))
                .claim(VERSION_CLAIM, tokenVersion)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    /** 簽章錯誤、過期或內容不完整時回傳空值。 */
    Optional<Token> verify(String value) {
        try {
            Jwt jwt = decoder.decode(value);
            Number version = jwt.getClaim(VERSION_CLAIM);
            if (version == null || jwt.getExpiresAt() == null) {
                return Optional.empty();
            }
            return Optional.of(new Token(Long.parseLong(jwt.getSubject()), UUID.fromString(jwt.getId()),
                    version.intValue(), jwt.getExpiresAt()));
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
