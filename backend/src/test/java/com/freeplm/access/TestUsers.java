package com.freeplm.access;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 直接建立不需更換密碼的測試帳號。 */
@Component
public class TestUsers {

    public static final String PASSWORD = "test-password";

    private final AccessMapper mapper;
    private final AuthMapper authMapper;
    private final String hash;

    TestUsers(AccessMapper mapper, AuthMapper authMapper, Passwords passwords) {
        this.mapper = mapper;
        this.authMapper = authMapper;
        this.hash = passwords.hash(PASSWORD);
    }

    @Transactional
    public String create(String username, String... roleCodes) {
        long id = mapper.insertUser(username, username + " 姓名", hash, null);
        authMapper.updatePassword(id, hash, false, id);
        for (String code : roleCodes) {
            mapper.insertUserRole(id, mapper.findRoleId(code));
        }
        return username;
    }
}
