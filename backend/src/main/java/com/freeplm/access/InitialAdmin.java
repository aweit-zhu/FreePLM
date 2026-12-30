package com.freeplm.access;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 全新資料庫啟動時建立第一位管理員，首次登入必須更換密碼。 */
@Component
@Order(0)
class InitialAdmin implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(InitialAdmin.class);

    private final AccessMapper mapper;
    private final Passwords passwords;
    private final AuditService audit;
    private final String password;

    InitialAdmin(AccessMapper mapper, Passwords passwords, AuditService audit,
            @Value("${freeplm.initial-admin-password}") String password) {
        this.mapper = mapper;
        this.passwords = passwords;
        this.audit = audit;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        mapper.lockAccess();
        if (mapper.countAllUsers() > 0) {
            return;
        }
        if (password.isBlank()) {
            log.warn("尚無任何使用者，請設定 FREEPLM_ADMIN_PASSWORD 後重新啟動以建立 admin 帳號");
            return;
        }
        passwords.validate("FREEPLM_ADMIN_PASSWORD", password);
        long id = mapper.insertUser("admin", "系統管理員", passwords.hash(password), null);
        mapper.insertUserRole(id, mapper.findRoleId("ADMIN"));
        audit.record(null, AuditAction.CREATE, new AuditService.Target(AuditSubject.USER, id, "admin"));
        log.info("已建立 admin 帳號，首次登入必須更換密碼");
    }
}
