package com.freeplm.access;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 供各畫面挑選人員，只提供啟用中人員的帳號與姓名。 */
@RestController
class PeopleController {

    record Person(long id, String username, String displayName) {
    }

    @Mapper
    interface PeopleMapper {
        @Select("""
                SELECT id, username, display_name FROM app_user
                WHERE active
                  AND (strpos(username, lower(#{keyword})) > 0 OR strpos(lower(display_name), lower(#{keyword})) > 0)
                ORDER BY display_name, username LIMIT 20
                """)
        List<Person> find(@Param("keyword") String keyword);
    }

    private final PeopleMapper mapper;

    PeopleController(PeopleMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping("/api/people")
    List<Person> find(@RequestParam(defaultValue = "") String keyword) {
        return mapper.find(keyword.strip());
    }
}
