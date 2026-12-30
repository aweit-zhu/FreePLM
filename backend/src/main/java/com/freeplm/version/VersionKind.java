package com.freeplm.version;

/** 有版次且需要出庫才能編輯的資料。table、subject 與 column 只用於組成 SQL。 */
public enum VersionKind {
    PART("零件", "part_revision", "part_id", "part_revision_id"),
    BOM("BOM", "bom_revision", "bom_id", "bom_revision_id");

    private final String label;
    private final String table;
    private final String subject;
    private final String column;

    VersionKind(String label, String table, String subject, String column) {
        this.label = label;
        this.table = table;
        this.subject = subject;
        this.column = column;
    }

    public String label() {
        return label;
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
