package com.freeplm.audit;

import java.util.Set;

/**
 * 稽核對象與可記錄的欄位。只有列在這裡的欄位會寫入，避免機密內容進入紀錄。
 */
public enum AuditSubject {
    USER(false, "username", "displayName", "active", "roles"),
    ROLE(false, "code", "name", "active", "permissions"),
    PRODUCT(true, "code", "name", "description", "phase", "member", "teamRole", "items"),
    PROJECT(true, "code", "name", "startDate", "endDate", "phase", "runState", "products", "member", "teamRole"),
    PART(true, "partNumber", "name", "specification", "category", "uom", "source", "scope", "products", "attributes",
            "similarPart", "grantedTo", "version", "checkedOutBy", "effectiveFrom", "obsoleteFrom", "manufacturerPart",
            "approvalStatus", "priority", "quote"),
    SUPPLIER(true, "code", "name", "manufacturer", "supplier", "contact", "active"),
    BOM(true, "partNumber", "description", "baseQuantity", "attributes", "lines", "version", "checkedOutBy",
            "effectiveFrom", "obsoleteFrom"),
    DOCUMENT(true, "documentNumber", "name", "type", "attributes", "files", "parts", "version", "checkedOutBy", "fileName",
            "effectiveFrom", "obsoleteFrom"),
    FORM(true, "formNumber", "formType", "title", "state", "owner", "team", "attributes", "attachments", "fileName",
            "step", "assignee", "result", "changeItems", "affectedItems", "sourceEcrs", "tasks", "effectiveFrom", "gateItem",
            "program", "eventId"),
    FORM_TYPE(false, "code", "name", "active", "numberPattern", "numberReset", "fields", "states", "transitions", "actions",
            "versionNo"),
    LIFECYCLE(false, "versionNo", "phases"),
    TEAM_ROLE(false, "name", "canEdit", "canManage", "active"),
    APPROVAL_FLOW(false, "versionNo", "steps"),
    APPROVAL_DELEGATION(false, "delegate", "startDate", "endDate"),
    PROGRAM(false, "name", "url", "timeoutSeconds", "maxAttempts", "outputs", "active", "secretChanged"),
    PART_CATEGORY(false, "code", "name", "parent", "active"),
    UOM(false, "code", "name", "decimalPlaces", "active"),
    CUSTOM_ATTRIBUTE(false, "target", "name", "dataType", "options", "required", "categories", "active", "order"),
    STORAGE_LOCATION(false, "name", "path", "current", "status", "warnPercent");

    private final boolean historyVisibleToAll;
    private final Set<String> fields;

    AuditSubject(boolean historyVisibleToAll, String... fields) {
        this.historyVisibleToAll = historyVisibleToAll;
        this.fields = Set.of(fields);
    }

    /** 工程資料的單筆歷程開放給所有登入者；帳號與設定則需要稽核查詢權限。 */
    public boolean historyVisibleToAll() {
        return historyVisibleToAll;
    }

    boolean allows(String field) {
        return fields.contains(field);
    }
}
