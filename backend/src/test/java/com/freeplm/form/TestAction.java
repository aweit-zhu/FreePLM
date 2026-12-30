package com.freeplm.form;

import com.freeplm.common.ApiException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 測試用的內建動作：在單據留言，並可依設定在寫入後失敗。 */
@Component
public class TestAction implements FormActionHandler {

    public static final String CODE = "TEST";

    private final JdbcClient jdbc;

    TestAction(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String label() {
        return "測試動作";
    }

    @Override
    public void run(FormContext c) {
        jdbc.sql("INSERT INTO doc_comment (form_id, author_id, body) VALUES (?, ?, ?)")
                .params(c.formId(), c.ownerId(), String.valueOf(c.settings().get("note"))).update();
        if (Boolean.TRUE.equals(c.settings().get("fail"))) {
            throw ApiException.conflict("test_failed", "動作失敗");
        }
    }
}
