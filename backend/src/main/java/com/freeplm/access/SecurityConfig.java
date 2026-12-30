package com.freeplm.access;

import com.freeplm.common.Problems;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;

@Configuration
@EnableMethodSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http, AuthService auth, Problems problems, AuthProperties properties)
            throws Exception {
        CookieCsrfTokenRepository csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfTokens.setCookieCustomizer(c -> c.secure(properties.cookieSecure()).sameSite("Lax").path("/"));
        return http
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 外部程式的回呼以簽章驗證，不使用 Cookie
                .csrf(c -> c.spa().csrfTokenRepository(csrfTokens).ignoringRequestMatchers("/api/program-callbacks/*"))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .logout(l -> l.disable())
                .requestCache(r -> r.disable())
                .addFilterBefore(new TokenFilter(auth, problems), AuthorizationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/auth/login", "/actuator/health/**", "/api/openapi/**", "/api/docs/**",
                                "/api/swagger-ui/**", "/api/program-callbacks/*", "/error")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, ex) -> problems.write(response,
                                HttpStatus.UNAUTHORIZED, "unauthenticated", "請先登入"))
                        .accessDeniedHandler((request, response, ex) -> {
                            boolean csrf = ex instanceof CsrfException;
                            problems.write(response, HttpStatus.FORBIDDEN, csrf ? "csrf_invalid" : "forbidden",
                                    csrf ? "請求驗證失敗，請再試一次" : "沒有執行此操作的權限");
                        }))
                .build();
    }

    /** 登入由 AuthService 處理；宣告此 Bean 以免 Spring Boot 建立預設帳號。 */
    @Bean
    UserDetailsService noDefaultUser() {
        return username -> {
            throw new UsernameNotFoundException(username);
        };
    }
}
