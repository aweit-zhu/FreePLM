package com.freeplm.version;

import java.util.Locale;

/** 有版次且需要出庫才能編輯的資料。table、subject 與 column 只用於組成 SQL。 */
public enum VersionKind {
    PART("零件", "part_revision", "part_id", "part_revision_id", "Item Change"),
    BOM("BOM", "bom_revision", "bom_id", "bom_revision_id", "BOM Apply"),
    DOCUMENT("文件", "document_revision", "document_id", "document_revision_id", "Document Change");

    private final String label;
    private final String table;
    private final String subject;
    private final String column;
    private final String changeForm;

    VersionKind(String label, String table, String subject, String column, String changeForm) {
        this.label = label;
        this.table = table;
        this.subject = subject;
        this.column = column;
        this.changeForm = changeForm;
    }

    public String label() {
        return label;
    }

    /** 發行與改版使用的單據。 */
    public String changeForm() {
        return changeForm;
    }

    /** 主檔的資料表。 */
    public String getMaster() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String getTable() {
        return table;
    }

    public String getSubject() {
        return subject;
    }

    public String getColumn() {
        return column;
    }
}
