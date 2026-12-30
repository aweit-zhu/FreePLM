package com.freeplm.access;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 系統權限。代碼由程式定義，角色與權限的對應可在畫面調整。檢視工程資料不需要權限。 */
public enum Permission {
    PART_EDIT("part.edit", "工程資料", "編輯零件與 BOM"),
    PART_CHANGE_SCOPE("part.change_scope", "工程資料", "變更已發行零件的歸屬"),
    PART_WAIVE_DUPLICATE("part.waive_duplicate", "工程資料", "放行重複料號"),
    DOCUMENT_EDIT("document.edit", "工程資料", "編輯文件與圖面"),
    CHECKOUT_FORCE_CANCEL("checkout.force_cancel", "工程資料", "強制取消他人出庫"),
    PRODUCT_MANAGE("product.manage", "工程資料", "建立產品與專案、指派經理"),
    SUPPLIER_MANAGE("supplier.manage", "供應商", "維護廠商、製造商料號與報價"),
    MANUFACTURER_PART_APPROVE("manufacturer_part.approve", "供應商", "核准製造商料號"),
    ECR_CREATE("ecr.create", "變更單據", "提出 ECR"),
    CHANGE_PART_CREATE("change.part.create", "變更單據", "建立 Item Change、BOM Apply"),
    CHANGE_DOCUMENT_CREATE("change.document.create", "變更單據", "建立 Document Change、ECN"),
    ECN_CLOSE("ecn.close", "變更單據", "結案他人的 ECN"),
    FORM_CREATE("form.create", "變更單據", "建立自訂單據"),
    ACCESS_MANAGE("access.manage", "系統設定", "維護人員、角色與權限"),
    SETTING_MASTER_DATA("setting.master_data", "系統設定", "維護零件分類與計量單位"),
    SETTING_ATTRIBUTE("setting.attribute", "系統設定", "維護自訂屬性"),
    SETTING_LIFECYCLE("setting.lifecycle", "系統設定", "維護生命週期與團隊角色"),
    SETTING_FORM_TYPE("setting.form_type", "系統設定", "維護單據類型"),
    SETTING_WORKFLOW("setting.workflow", "系統設定", "維護簽核流程、改派與移交單據"),
    SETTING_PROGRAM("setting.program", "系統設定", "維護外部程式"),
    SETTING_STORAGE("setting.storage", "系統設定", "維護檔案儲存位置"),
    AUDIT_VIEW("audit.view", "系統設定", "查詢全系統稽核紀錄");

    private static final Map<String, Permission> BY_CODE = Arrays.stream(values())
            .collect(Collectors.toMap(Permission::code, Function.identity()));

    private final String code;
    private final String group;
    private final String label;

    Permission(String code, String group, String label) {
        this.code = code;
        this.group = group;
        this.label = label;
    }

    public String code() {
        return code;
    }

    public String group() {
        return group;
    }

    public String label() {
        return label;
    }

    static boolean exists(String code) {
        return BY_CODE.containsKey(code);
    }
}
