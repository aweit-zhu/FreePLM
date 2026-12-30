package com.freeplm.access;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;

/** 具備指定系統權限的啟用中人員，用於決定通知對象與檢查指派對象。 */
@Component
public class PermissionHolders {

    @Mapper
    interface HolderMapper {
        @Select("""
                SELECT DISTINCT u.id FROM app_user u JOIN user_role ur ON ur.user_id = u.id
                JOIN role r ON r.id = ur.role_id AND r.active JOIN role_permission p ON p.role_id = r.id
                WHERE u.active AND p.permission_code = #{code} ORDER BY u.id
                """)
        List<Long> find(String code);

        @Select("""
                SELECT EXISTS (SELECT 1 FROM app_user u JOIN user_role ur ON ur.user_id = u.id
                    JOIN role r ON r.id = ur.role_id AND r.active JOIN role_permission p ON p.role_id = r.id
                    WHERE u.active AND u.id = #{userId} AND p.permission_code = #{code})
                """)
        boolean holds(@Param("userId") long userId, @Param("code") String code);
    }

    private final HolderMapper mapper;

    PermissionHolders(HolderMapper mapper) {
        this.mapper = mapper;
    }

    public List<Long> find(Permission permission) {
        return mapper.find(permission.code());
    }

    /** 指定人員是否啟用中且具備權限。 */
    public boolean holds(long userId, String permissionCode) {
        return mapper.holds(userId, permissionCode);
    }
}
