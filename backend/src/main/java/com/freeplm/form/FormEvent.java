package com.freeplm.form;

import static com.freeplm.form.StateCategory.APPROVED;
import static com.freeplm.form.StateCategory.COMPLETED;
import static com.freeplm.form.StateCategory.DRAFT;
import static com.freeplm.form.StateCategory.IN_PROGRESS;
import static com.freeplm.form.StateCategory.IN_REVIEW;
import static com.freeplm.form.StateCategory.TERMINATED;

import java.util.Set;

/** 觸發狀態切換的事件，以及各事件允許的起訖分類。手動切換不能取代簽核，因此不能由草稿或簽核中開始。 */
public enum FormEvent {
    SUBMIT("送簽", Set.of(DRAFT), Set.of(IN_REVIEW)),
    APPROVE("核准", Set.of(IN_REVIEW), Set.of(APPROVED, IN_PROGRESS, COMPLETED)),
    RETURN("退回", Set.of(IN_REVIEW), Set.of(DRAFT)),
    REJECT("否決", Set.of(IN_REVIEW), Set.of(TERMINATED)),
    WITHDRAW("撤回", Set.of(IN_REVIEW), Set.of(DRAFT)),
    CANCEL("取消", Set.of(DRAFT, APPROVED), Set.of(TERMINATED)),
    MANUAL("手動", Set.of(APPROVED, IN_PROGRESS), Set.of(APPROVED, IN_PROGRESS, COMPLETED, TERMINATED)),
    /** 由內建單據的程式觸發，不能在設定中新增。 */
    SYSTEM("系統", Set.of(APPROVED, IN_PROGRESS), Set.of(APPROVED, IN_PROGRESS, COMPLETED));

    private final String label;
    private final Set<StateCategory> from;
    private final Set<StateCategory> to;

    FormEvent(String label, Set<StateCategory> from, Set<StateCategory> to) {
        this.label = label;
        this.from = from;
        this.to = to;
    }

    public String label() {
        return label;
    }

    boolean allows(StateCategory source, StateCategory target) {
        return from.contains(source) && to.contains(target);
    }
}
