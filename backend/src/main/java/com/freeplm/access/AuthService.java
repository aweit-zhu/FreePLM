package com.freeplm.access;

import com.freeplm.access.AuthMapper.Account;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthService {

    record Login(CurrentUser user, String token) {
    }

    private final AuthMapper mapper;
    private final TokenService tokens;
    private final Passwords passwords;
    private final AuditService audit;
    private final AuthProperties properties;
    private final Clock clock;

    AuthService(AuthMapper mapper, TokenService tokens, Passwords passwords, AuditService audit,
            AuthProperties properties, Clock clock) {
        this.mapper = mapper;
        this.tokens = tokens;
        this.passwords = passwords;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    /** 失敗時回傳空值而不拋出例外，讓失敗次數與稽核能夠提交。 */
    @Transactional
    public Optional<Login> login(String username, String password) {
        String name = username.strip().toLowerCase(Locale.ROOT);
        Account account = mapper.lockByUsername(name);
        boolean matched = passwords.matches(password, account == null ? null : account.passwordHash());
        Instant now = clock.instant();
        boolean locked = account != null && account.lockedUntil() != null && account.lockedUntil().isAfter(now);

        if (account == null || !account.active() || locked || !matched) {
            if (account != null && account.active() && !locked) {
                countFailure(account, now);
            }
            audit.record(null, AuditAction.LOGIN_FAILED,
                    new AuditService.Target(AuditSubject.USER, account == null ? null : account.id(), name));
            return Optional.empty();
        }
        mapper.updateFailures(account.id(), 0, null);
        audit.record(account.id(), AuditAction.LOGIN, target(account));
        return Optional.of(issue(account, account.tokenVersion(), account.mustChangePassword()));
    }

    private void countFailure(Account account, Instant now) {
        // 前一次鎖定已到期時重新計算
        int count = (account.lockedUntil() == null ? account.failedCount() : 0) + 1;
        Instant until = count >= properties.maxFailures() ? now.plus(properties.lockDuration()) : null;
        mapper.updateFailures(account.id(), count, until);
    }

    /** 每次請求檢查權杖並載入目前權限。 */
    @Transactional(readOnly = true)
    public Optional<CurrentUser> authenticate(String token) {
        return tokens.verify(token).flatMap(t -> Optional.ofNullable(mapper.findValid(t))
                .map(a -> user(a, a.mustChangePassword(), mapper.permissions(a.id()), t)));
    }

    @Transactional
    public void logout(CurrentUser user) {
        mapper.revoke(user.tokenId(), user.id(), user.tokenExpiresAt());
    }

    @Transactional
    public Login changePassword(CurrentUser user, String currentPassword, String newPassword) {
        Account account = mapper.lockById(user.id());
        if (!passwords.matches(currentPassword, account.passwordHash())) {
            throw ApiException.invalid("currentPassword", "wrong_password", "目前密碼不正確");
        }
        passwords.validate("newPassword", newPassword);
        if (currentPassword.equals(newPassword)) {
            throw ApiException.invalid("newPassword", "same_password", "新密碼不可與目前密碼相同");
        }
        int version = mapper.updatePassword(user.id(), passwords.hash(newPassword), false, user.id());
        audit.record(user.id(), AuditAction.PASSWORD_CHANGED, target(account));
        return issue(account, version, false);
    }

    @Scheduled(cron = "0 7 * * * *")
    @Transactional
    public void deleteExpiredRevocations() {
        mapper.deleteExpiredRevocations(clock.instant());
    }

    private Login issue(Account account, int tokenVersion, boolean mustChange) {
        String value = tokens.issue(account.id(), tokenVersion);
        TokenService.Token token = tokens.verify(value).orElseThrow();
        return new Login(user(account, mustChange, mapper.permissions(account.id()), token), value);
    }

    private static CurrentUser user(Account a, boolean mustChange, Set<String> permissions, TokenService.Token t) {
        return new CurrentUser(a.id(), a.username(), a.displayName(), mustChange, Set.copyOf(permissions), t.tokenId(),
                t.expiresAt());
    }

    private static AuditService.Target target(Account account) {
        return new AuditService.Target(AuditSubject.USER, account.id(), account.username());
    }
}
