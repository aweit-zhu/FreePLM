package com.freeplm.attribute;

public enum AttributeType {
    TEXT("文字"), NUMBER("數字"), DATE("日期"), SELECT("選單");

    private final String label;

    AttributeType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
