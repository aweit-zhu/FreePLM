package com.freeplm.form;

import com.freeplm.common.ApiException.FieldError;
import com.freeplm.form.FormConfig.Action;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormConfig.FieldOptions;
import com.freeplm.form.FormConfig.RequiredAt;
import com.freeplm.form.FormConfig.State;
import com.freeplm.form.FormConfig.Transition;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

/** 發布前的完整檢查，一次列出所有問題。 */
final class FormConfigRules {

    /** 每種單據都必須具備的切換，才能完成送簽、簽核與取消。 */
    private static final Set<FormEvent> REQUIRED = EnumSet.of(FormEvent.SUBMIT, FormEvent.APPROVE, FormEvent.RETURN,
            FormEvent.REJECT, FormEvent.WITHDRAW, FormEvent.CANCEL);
    static final int MAX_TEXT = 1000;
    static final int MAX_LONG_TEXT = 10_000;

    private final List<FieldError> errors = new ArrayList<>();

    private FormConfigRules() {
    }

    static List<FieldError> check(FormConfig config, Set<Long> teamRoles, Predicate<String> handlerExists,
            LongPredicate endpointActive) {
        FormConfigRules rules = new FormConfigRules();
        String problem = NumberPattern.problem(config.numberPattern(), config.numberReset());
        if (problem != null) {
            rules.add("numberPattern", "invalid_pattern", problem);
        }
        rules.fields(config.fields());
        rules.states(config.states());
        rules.transitions(config, teamRoles);
        rules.actions(config.actions(), handlerExists, endpointActive);
        return rules.errors;
    }

    /** base 中鎖定的項目必須保留；名稱可以修改。 */
    static List<FieldError> checkLocked(FormConfig base, FormConfig config) {
        FormConfigRules rules = new FormConfigRules();
        for (Field f : base.fields()) {
            if (f.locked() && config.fields().stream().noneMatch(x -> f.key().equals(x.key()) && x.dataType() == f.dataType()
                    && x.requiredAt() == f.requiredAt() && x.options().equals(f.options()))) {
                rules.add("fields", "locked", "內建屬性「" + f.label() + "」不能移除或變更類型");
            }
        }
        for (State s : base.states()) {
            if (s.locked() && config.states().stream().noneMatch(x -> x.code().equals(s.code()) && x.category() == s.category())) {
                rules.add("states", "locked", "內建狀態「" + s.label() + "」不能移除或變更分類");
            }
        }
        for (Transition t : base.transitions()) {
            if (t.locked() && config.transitions().stream().noneMatch(x -> same(t, x))) {
                rules.add("transitions", "locked", "內建的「" + t.event().label() + "」切換不能移除");
            }
        }
        for (Action a : base.actions()) {
            if (a.locked() && config.actions().stream().noneMatch(x -> same(a, x))) {
                rules.add("actions", "locked", "內建動作 " + a.handler() + " 不能移除");
            }
        }
        return rules.errors;
    }

    static boolean same(Transition a, Transition b) {
        return a.from().equals(b.from()) && a.to().equals(b.to()) && a.event() == b.event();
    }

    static boolean same(Action a, Action b) {
        return a.event() == b.event() && Objects.equals(a.handler(), b.handler())
                && Objects.equals(a.endpointId(), b.endpointId()) && a.settings().equals(b.settings());
    }

    private void fields(List<Field> fields) {
        Set<String> labels = new HashSet<>();
        for (int i = 0; i < fields.size(); i++) {
            Field f = fields.get(i);
            String path = "fields[" + i + "]";
            if (!labels.add(f.label())) {
                add(path + ".label", "duplicate_label", "屬性名稱「" + f.label() + "」重複");
            }
            if (f.locked()) {
                continue;
            }
            FieldOptions o = f.options();
            switch (f.dataType()) {
                case CORE -> add(path + ".dataType", "invalid_type", "「" + f.label() + "」不能使用這個類型");
                case SELECT -> {
                    if (o.choices().isEmpty() || o.choices().stream().anyMatch(String::isBlank)
                            || new HashSet<>(o.choices()).size() != o.choices().size()) {
                        add(path + ".options", "invalid_options", "選單「" + f.label() + "」至少需要一個選項，且不能空白或重複");
                    }
                }
                case TEXT, LONG_TEXT -> {
                    int limit = maxLength(f.dataType());
                    if (o.maxLength() != null && (o.maxLength() < 1 || o.maxLength() > limit)) {
                        add(path + ".options", "invalid_options", "「" + f.label() + "」的長度上限須為 1 至 " + limit);
                    }
                }
                case NUMBER -> {
                    if (o.min() != null && o.max() != null && o.min().compareTo(o.max()) > 0) {
                        add(path + ".options", "invalid_options", "「" + f.label() + "」的最小值不能大於最大值");
                    }
                }
                case ATTACHMENT -> {
                    if (f.requiredAt() == RequiredAt.CREATE) {
                        add(path + ".requiredAt", "invalid_required", "附件「" + f.label() + "」在建立單據後才能上傳，只能設為送簽時必填");
                    }
                }
                default -> {
                    // 其他類型沒有額外設定
                }
            }
        }
    }

    static int maxLength(FieldType type) {
        return type == FieldType.LONG_TEXT ? MAX_LONG_TEXT : MAX_TEXT;
    }

    private void states(List<State> states) {
        Set<String> codes = new HashSet<>();
        Set<String> labels = new HashSet<>();
        for (int i = 0; i < states.size(); i++) {
            State s = states.get(i);
            if (!s.code().matches("[A-Z][A-Z0-9_]*")) {
                add("states[" + i + "].code", "invalid_code", "狀態代碼「" + s.code() + "」須以大寫英文開頭，只能使用大寫英文、數字與 _");
            }
            if (!codes.add(s.code()) || !labels.add(s.label())) {
                add("states[" + i + "].label", "duplicate_state", "狀態「" + s.label() + "」的代碼或名稱重複");
            }
        }
        for (StateCategory c : List.of(StateCategory.DRAFT, StateCategory.IN_REVIEW)) {
            if (states.stream().filter(s -> s.category() == c).count() != 1) {
                add("states", "state_required", "必須剛好有一個分類為「" + c.label() + "」的狀態");
            }
        }
        for (StateCategory c : List.of(StateCategory.COMPLETED, StateCategory.TERMINATED)) {
            if (states.stream().noneMatch(s -> s.category() == c)) {
                add("states", "state_required", "至少需要一個分類為「" + c.label() + "」的狀態");
            }
        }
    }

    private void transitions(FormConfig config, Set<Long> teamRoles) {
        Map<String, State> states = new HashMap<>();
        config.states().forEach(s -> states.put(s.code(), s));
        Set<String> seen = new HashSet<>();
        Set<FormEvent> missing = EnumSet.copyOf(REQUIRED);
        for (int i = 0; i < config.transitions().size(); i++) {
            Transition t = config.transitions().get(i);
            String path = "transitions[" + i + "]";
            State from = states.get(t.from());
            State to = states.get(t.to());
            if (from == null || to == null) {
                add(path, "state_not_found", "「" + t.event().label() + "」切換使用了不存在的狀態");
                continue;
            }
            String name = "「" + from.label() + " → " + to.label() + "」";
            boolean repeatable = t.event() == FormEvent.MANUAL || t.event() == FormEvent.SYSTEM;
            if (!seen.add(t.from() + ">" + t.event() + (repeatable ? ">" + t.to() : ""))) {
                add(path, "duplicate_transition", name + "的「" + t.event().label() + "」切換重複");
            }
            if (!t.event().allows(from.category(), to.category()) || t.from().equals(t.to())
                    || t.event() == FormEvent.SYSTEM && !t.locked()) {
                add(path, "invalid_transition", name + "不能使用「" + t.event().label() + "」切換");
            } else if (from.category() != StateCategory.APPROVED || t.event() != FormEvent.CANCEL) {
                missing.remove(t.event());
            }
            if (t.event() == FormEvent.MANUAL ? !teamRoles.contains(t.teamRoleId()) : t.teamRoleId() != null) {
                add(path + ".teamRoleId", "invalid_role", t.event() == FormEvent.MANUAL
                        ? name + "須指定可操作的團隊角色" : name + "不能指定團隊角色");
            }
        }
        missing.forEach(e -> add("transitions", "transition_required", "缺少「" + e.label() + "」的狀態切換"));
    }

    private void actions(List<Action> actions, Predicate<String> handlerExists, LongPredicate endpointActive) {
        Set<List<Object>> calls = new HashSet<>();
        for (int i = 0; i < actions.size(); i++) {
            Action a = actions.get(i);
            if ((a.handler() == null) == (a.endpointId() == null)) {
                add("actions[" + i + "]", "action_required", "「" + a.event().label() + "」的動作沒有選擇要執行的內容");
            } else if (a.endpointId() != null) {
                if (!endpointActive.test(a.endpointId())) {
                    add("actions[" + i + "].endpointId", "endpoint_unavailable", "「" + a.event().label() + "」呼叫的外部程式不存在或已停用");
                } else if (!calls.add(List.of(a.event(), a.endpointId()))) {
                    add("actions[" + i + "].endpointId", "duplicate_call", "「" + a.event().label() + "」重複呼叫同一個外部程式");
                }
            } else if (!a.locked() && !handlerExists.test(a.handler())) {
                add("actions[" + i + "].handler", "handler_not_found", "沒有內建動作 " + a.handler() + "，或不適用於這種單據");
            }
        }
    }

    private void add(String field, String code, String message) {
        errors.add(new FieldError(field, code, message));
    }
}
