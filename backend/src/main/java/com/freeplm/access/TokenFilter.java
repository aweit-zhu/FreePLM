package com.freeplm.access;

import com.freeplm.common.Problems;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/** 每次請求以 Cookie 中的 JWT 辨識使用者。不註冊為 Bean，避免被加入一般 Servlet filter。 */
class TokenFilter extends OncePerRequestFilter {

    /** 必須更換密碼時仍可使用的功能。 */
    private static final Set<String> ALLOWED_BEFORE_CHANGE = Set.of("/api/auth/me", "/api/auth/password",
            "/api/auth/logout", "/api/auth/login");

    private final AuthService service;
    private final Problems problems;

    TokenFilter(AuthService service, Problems problems) {
        this.service = service;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Cookie cookie = WebUtils.getCookie(request, AuthController.COOKIE);
        CurrentUser user = cookie == null ? null : service.authenticate(cookie.getValue()).orElse(null);
        if (user != null) {
            if (user.mustChangePassword() && !ALLOWED_BEFORE_CHANGE.contains(request.getRequestURI())) {
                problems.write(response, HttpStatus.FORBIDDEN, "password_change_required", "請先變更密碼");
                return;
            }
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null,
                    AuthorityUtils.createAuthorityList(user.permissions())));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }
}
