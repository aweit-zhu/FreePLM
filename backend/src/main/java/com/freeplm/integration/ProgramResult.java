package com.freeplm.integration;

public enum ProgramResult {
    PASS("通過"), ADD_APPROVAL("需要加簽"), RETURN("退回"), REJECT("否決");

    private final String label;

    ProgramResult(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
