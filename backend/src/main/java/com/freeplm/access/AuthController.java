package com.freeplm.access;

import com.freeplm.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
class AuthController {

    static final String COOKIE = "freeplm_token";

    record LoginRequest(@NotBlank @Size(max = 50) String username, @NotBlank @Size(max = 200) String password) {
    }

    record PasswordRequest(@NotBlank @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 200) String newPassword) {
    }

    record Me(long id, String username, String displayName, boolean mustChangePassword, Set<String> permissions,
            Instant expiresAt) {
        static Me of(CurrentUser u) {
            return new Me(u.id(), u.username(), u.displayName(), u.mustChangePassword(), u.permissions(),
                    u.tokenExpiresAt());
        }
    }

    private final AuthService service;
    private final AuthProperties properties;

    AuthController(AuthService service, AuthProperties properties) {
        this.service = service;
        this.properties = properties;
    }

    @PostMapping("/login")
    ResponseEntity<Me> login(@Valid @RequestBody LoginRequest request) {
        AuthService.Login login = service.login(request.username(), request.password())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "login_failed", "帳號或密碼錯誤", List.of()));
        return withToken(login);
    }

    @GetMapping("/me")
    Me me(@AuthenticationPrincipal CurrentUser user) {
        return Me.of(user);
    }

    @PostMapping("/password")
    ResponseEntity<Me> changePassword(@Valid @RequestBody PasswordRequest request,
            @AuthenticationPrincipal CurrentUser user) {
        return withToken(service.changePassword(user, request.currentPassword(), request.newPassword()));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@AuthenticationPrincipal CurrentUser user) {
        service.logout(user);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    private ResponseEntity<Me> withToken(AuthService.Login login) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(login.token(), properties.tokenLifetime()))
                .body(Me.of(login.user()));
    }

    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(properties.cookieSecure()).sameSite("Lax")
                .path("/api").maxAge(maxAge).build().toString();
    }
}
