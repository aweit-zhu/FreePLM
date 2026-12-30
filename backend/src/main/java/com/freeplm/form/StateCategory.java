package com.freeplm.form;

/** 狀態的系統分類。狀態名稱可以自訂，系統行為依分類判斷。 */
public enum StateCategory {
    DRAFT("草稿"), IN_REVIEW("簽核中"), APPROVED("已核准"), IN_PROGRESS("執行中"), COMPLETED("完成"), TERMINATED("終止");

    private final String label;

    StateCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean closed() {
        return this == COMPLETED || this == TERMINATED;
    }
}
