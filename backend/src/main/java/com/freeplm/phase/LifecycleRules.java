package com.freeplm.phase;

import com.freeplm.common.ApiException.FieldError;
import com.freeplm.lifecycle.TeamSubject.Kind;
import com.freeplm.phase.LifecycleConfig.GateConfig;
import com.freeplm.phase.LifecycleConfig.PhaseCategory;
import com.freeplm.phase.LifecycleConfig.PhaseConfig;
import com.freeplm.phase.PhaseMapper.GateKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 儲存與發布階段設定前的檢查，一次列出所有問題。 */
final class LifecycleRules {

    private LifecycleRules() {
    }

    /** roles 為啟用中且適用於此類團隊的角色。 */
    static List<FieldError> check(Kind kind, LifecycleConfig config, Set<Long> roles) {
        List<FieldError> errors = new ArrayList<>();
        List<PhaseConfig> phases = config.phases();
        if (phases.size() < 2) {
            errors.add(new FieldError("phases", "phase_required", "至少需要兩個階段"));
        }
        Set<String> labels = new HashSet<>();
        boolean ec = false;
        for (int i = 0; i < phases.size(); i++) {
            PhaseConfig p = phases.get(i);
            String path = "phases[" + i + "]";
            if (!labels.add(p.label())) {
                errors.add(new FieldError(path + ".label", "duplicate_label", "階段名稱「" + p.label() + "」重複"));
            }
            if (p.category() == (kind == Kind.PRODUCT ? PhaseCategory.CLOSED : PhaseCategory.DISCONTINUED)) {
                errors.add(new FieldError(path + ".category", "invalid_category",
                        "「" + p.label() + "」不能使用「" + p.category().label + "」分類"));
            }
            if (kind == Kind.PROJECT && p.requiresEc()) {
                errors.add(new FieldError(path + ".requiresEc", "invalid_requires_ec", "只有產品階段可以指定必須走 EC"));
            } else if (ec && !p.requiresEc()) {
                errors.add(new FieldError(path + ".requiresEc", "invalid_requires_ec",
                        "「" + p.label() + "」之前的階段已經必須走 EC，之後的階段也必須走 EC"));
            }
            ec |= kind == Kind.PRODUCT && p.requiresEc();
            checkGates(kind, p, path, roles, errors);
        }
        // 專案進入結案階段後就不再變動，因此只能是最後一個階段
        if (kind == Kind.PROJECT && (phases.get(phases.size() - 1).category() != PhaseCategory.CLOSED
                || phases.stream().filter(p -> p.category() == PhaseCategory.CLOSED).count() != 1)) {
            errors.add(new FieldError("phases", "closing_phase_required", "專案的最後一個階段須為「結案」分類，且只能有一個"));
        }
        return errors;
    }

    private static void checkGates(Kind kind, PhaseConfig phase, String path, Set<Long> roles, List<FieldError> errors) {
        Set<String> used = new HashSet<>();
        for (int i = 0; i < phase.gates().size(); i++) {
            GateConfig g = phase.gates().get(i);
            String at = path + ".gates[" + i + "]";
            String name = "「" + phase.label() + "」的檢查項目「" + g.description() + "」";
            if (g.kind() == GateKind.AUTO) {
                boolean exists = Arrays.stream(PhaseCheck.values()).anyMatch(c -> c.kind == kind && c.name().equals(g.checkCode()));
                if (!exists || g.teamRoleId() != null) {
                    errors.add(new FieldError(at + ".checkCode", "invalid_check", name + "沒有選擇適用的自動檢查"));
                } else if (!used.add(g.checkCode())) {
                    errors.add(new FieldError(at + ".checkCode", "duplicate_check", name + "的自動檢查重複"));
                }
            } else if (g.checkCode() != null || g.teamRoleId() == null || !roles.contains(g.teamRoleId())) {
                errors.add(new FieldError(at + ".teamRoleId", "invalid_role", name + "需要選擇使用中的團隊角色"));
            }
        }
    }
}
