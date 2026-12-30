package com.freeplm.supplier;

/** 製造商料號的狀態，除了新增時的評估中，都由品保變更。 */
enum MpnStatus {
    EVALUATING("評估中"), APPROVED("已核准"), DISABLED("已停用");

    private final String label;

    MpnStatus(String label) {
        this.label = label;
    }

    String label() {
        return label;
    }
}
