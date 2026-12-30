package com.freeplm.access;

import java.util.Map;
import java.util.TreeMap;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 示範帳號，只在 demo profile 建立。密碼公開在 README，不可用於正式系統。 */
@Component
@Profile("demo")
public class DemoAccounts {

    public static final String PASSWORD = "demo-pass-1";

    private record Account(String username, String displayName, String role) {
    }

    private static final Account[] ACCOUNTS = {
            new Account("sysadmin", "林志豪", "ADMIN"),
            new Account("rd", "林小華", "RD_ENGINEER"),
            new Account("rd2", "張大同", "RD_ENGINEER"),
            new Account("lead", "陳怡君", "RD_MANAGER"),
            new Account("qa", "李國豪", "QA"),
            new Account("pur", "劉雅婷", "PURCHASING"),
            new Account("mfg", "黃建宏", "MANUFACTURING"),
            new Account("doc", "吳佩珊", "DOC_CONTROL"),
            new Account("pm", "王志明", "VIEWER"),
    };

    private final AccessMapper mapper;
    private final AuthMapper auth;
    private final Passwords passwords;

    DemoAccounts(AccessMapper mapper, AuthMapper auth, Passwords passwords) {
        this.mapper = mapper;
        this.auth = auth;
        this.passwords = passwords;
    }

    /**
     * 建立所有示範帳號，傳回帳號與編號。系統已有 admin 以外的人員時不建立並傳回空的結果，
     * 因此重新啟動不會重複建立，也不會在使用中的系統加入公開密碼的帳號。
     */
    @Transactional
    public Map<String, Long> create() {
        mapper.lockAccess();
        Map<String, Long> ids = new TreeMap<>();
        if (mapper.countAllUsers() > 1) {
            return ids;
        }
        String hash = passwords.hash(PASSWORD);
        for (Account a : ACCOUNTS) {
            long id = mapper.insertUser(a.username(), a.displayName(), hash, null);
            mapper.insertUserRole(id, mapper.findRoleId(a.role()));
            auth.updatePassword(id, hash, false, id);
            ids.put(a.username(), id);
        }
        return ids;
    }
}
