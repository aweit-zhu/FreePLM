package com.freeplm.access;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;

/** 具備指定系統權限的啟用中人員，用於決定通知對象。 */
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
    }

    private final HolderMapper mapper;

    PermissionHolders(HolderMapper mapper) {
        this.mapper = mapper;
    }

    public List<Long> find(Permission permission) {
        return mapper.find(permission.code());
    }
}
