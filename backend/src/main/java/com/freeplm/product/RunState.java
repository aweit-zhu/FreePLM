package com.freeplm.product;

/** 專案的執行狀態。CLOSED 只能經由結案的階段審查進入。 */
enum RunState {
    ACTIVE("進行中"), PAUSED("暫停"), CANCELLED("已取消"), CLOSED("已結案");

    final String label;

    RunState(String label) {
        this.label = label;
    }

    /** 已結案或已取消的專案不能恢復。 */
    boolean canChangeTo(RunState target) {
        return switch (this) {
            case ACTIVE -> target == PAUSED || target == CANCELLED;
            case PAUSED -> target == ACTIVE || target == CANCELLED;
            default -> false;
        };
    }
}
