package com.freeplm.document;

public enum DocumentType {
    DRAWING("圖面"), SPECIFICATION("規格書"), TEST_REPORT("測試報告"), OTHER("其他");

    private final String label;

    DocumentType(String label) {
        this.label = label;
    }

    String label() {
        return label;
    }
}
