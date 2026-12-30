package com.freeplm.phase;

import com.freeplm.common.NoNullElements;
import com.freeplm.phase.PhaseMapper.GateKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 產品或專案的一份階段設定，階段與檢查項目依順序排列。 */
record LifecycleConfig(@NotNull @Size(min = 1, max = 20) @NoNullElements @Valid List<PhaseConfig> phases) {

    /** 系統分類。CLOSED 為專案結案。 */
    enum PhaseCategory {
        PLANNING("規劃"), DEVELOPMENT("開發"), PILOT("試產"), PRODUCTION("量產"), DISCONTINUED("停產"), CLOSED("結案");

        final String label;

        PhaseCategory(String label) {
            this.label = label;
        }
    }

    /** code 省略代表新階段，由系統產生；同一階段在各版本的代碼相同。requiresEc 限產品。 */
    record PhaseConfig(@Size(max = 20) String code, @NotBlank @Size(max = 50) String label, @NotNull PhaseCategory category,
            @NotNull Boolean requiresEc, @NotNull @Size(max = 30) @NoNullElements @Valid List<GateConfig> gates) {
    }

    /** 自動檢查使用 checkCode，人工確認使用 teamRoleId。 */
    record GateConfig(@NotNull GateKind kind, @Size(max = 50) String checkCode, @NotBlank @Size(max = 200) String description,
            Long teamRoleId, @NotNull Boolean required) {
    }
}
