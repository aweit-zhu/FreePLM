package com.freeplm.phase;

import com.freeplm.lifecycle.TeamSubject.Kind;

/** 可以設定為檢查項目的自動檢查，名稱與 phase_gate_item.check_code 相同。 */
enum PhaseCheck {
    /** 每個成品料號都有已發行的 BOM。 */
    FINISHED_BOM_RELEASED(Kind.PRODUCT, "成品 BOM 已發行"),
    DEDICATED_PARTS_RELEASED(Kind.PRODUCT, "專用零件已發行"),
    /** 關聯到專用零件或成品的文件。 */
    DOCUMENTS_RELEASED(Kind.PRODUCT, "相關圖面與文件已發行"),
    /** 專案結束後，產品團隊仍有人負責專用資料。 */
    PRODUCT_TEAMS_READY(Kind.PROJECT, "對應產品已有產品經理與研發成員"),
    NO_OPEN_FORMS(Kind.PROJECT, "沒有進行中的單據");

    final Kind kind;
    final String label;

    PhaseCheck(Kind kind, String label) {
        this.kind = kind;
        this.label = label;
    }
}
