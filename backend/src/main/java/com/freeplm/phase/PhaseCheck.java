package com.freeplm.phase;

import com.freeplm.lifecycle.TeamSubject.Kind;

/** 可以設定為檢查項目的自動檢查，名稱與 phase_gate_item.check_code 相同。 */
enum PhaseCheck {
    /** 每個成品料號都有已發行的 BOM。 */
    FINISHED_BOM_RELEASED(Kind.PRODUCT),
    DEDICATED_PARTS_RELEASED(Kind.PRODUCT),
    /** 關聯到專用零件或成品的文件。 */
    DOCUMENTS_RELEASED(Kind.PRODUCT),
    /** 專案結束後，產品團隊仍有人負責專用資料。 */
    PRODUCT_TEAMS_READY(Kind.PROJECT),
    NO_OPEN_FORMS(Kind.PROJECT);

    final Kind kind;

    PhaseCheck(Kind kind) {
        this.kind = kind;
    }
}
