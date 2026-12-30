package com.freeplm.version;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.Texts;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import com.freeplm.version.VersionMapper.Checkout;
import com.freeplm.version.VersionMapper.Iteration;
import com.freeplm.version.VersionMapper.Snapshot;
import com.freeplm.version.VersionMapper.SubjectRow;
import com.freeplm.version.VersionedData.Description;
import com.freeplm.version.VersionedData.Head;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 出庫、入庫與小版本。編輯只改工作副本，入庫時才檢查並寫入正式表，因此其他人只看得到已入庫的內容。 */
@Service
public class VersionService {

    /**
     * 目前的出庫狀態。denied 為不能出庫的原因，可以出庫時為 null；workingCopy 與 version 只提供給出庫者。
     */
    public record Status(Long userId, String userName, Instant checkedOutAt, boolean mine, String denied,
            boolean canForceCancel, JsonNode workingCopy, Integer version) {
    }

    /** changed 為 false 時沒有產生新的小版本。 */
    public record CheckinResult(String version, boolean changed) {
    }

    public record IterationComparison(String left, String right, Comparison comparison) {
    }

    /**
     * 一筆資料的最新版次。released 開頭為最新的已發行版次，從未發行時為 null；holderId 與 heldBy 為出庫者與說明，在庫時為 null；
     * formId 與 formNumber 為占用這筆資料的單據。
     */
    public record Subject(VersionKind kind, Head latest, LocalDate obsoleteFrom, Long releasedId, String releasedRev,
            LocalDate releasedFrom, Long holderId, String heldBy, Long formId, String formNumber) {

        public String number() {
            return latest.number();
        }

        public boolean released() {
            return releasedId != null;
        }
    }

    private final VersionMapper mapper;
    private final Map<VersionKind, VersionedData> data;
    private final EditScopePolicy policy;
    private final AuditService audit;
    private final SearchIndex search;
    private final NotificationService notifications;

    VersionService(VersionMapper mapper, List<VersionedData> data, EditScopePolicy policy, AuditService audit,
            SearchIndex search, NotificationService notifications) {
        this.mapper = mapper;
        this.data = data.stream().collect(Collectors.toMap(VersionedData::kind, Function.identity()));
        this.policy = policy;
        this.audit = audit;
        this.search = search;
        this.notifications = notifications;
    }

    // ---- 出庫 ----

    @Transactional(readOnly = true)
    public Status status(VersionKind kind, long revisionId, CurrentUser me) {
        Head head = require(kind, revisionId, false);
        Checkout c = mapper.findCheckout(kind, revisionId);
        boolean mine = c != null && c.userId() == me.id();
        String denied = c != null ? heldBy(head, c) : denied(kind, head, me);
        if (c == null) {
            return new Status(null, null, null, false, denied, false, null, null);
        }
        return new Status(c.userId(), c.userName(), c.checkedOutAt(), mine, denied,
                !mine && me.has(Permission.CHECKOUT_FORCE_CANCEL),
                mine ? data.get(kind).refresh(revisionId, c.workingCopy()) : null, mine ? c.version() : null);
    }

    @Transactional
    public void checkout(VersionKind kind, long revisionId, CurrentUser me) {
        Head head = require(kind, revisionId, true);
        Checkout held = mapper.findCheckout(kind, revisionId);
        if (held != null) {
            throw ApiException.conflict("checked_out", heldBy(head, held));
        }
        requireDraft(kind, head);
        policy.requireEdit(me, data.get(kind).permission(), head.productIds());
        mapper.insertCheckout(kind, revisionId, me.id(), head.iterationNo(), data.get(kind).read(revisionId));
        record(kind, head, AuditAction.CHECKED_OUT, null, Map.of("version", head.label()), null, me);
    }

    /**
     * 儲存工作副本。edit 由目前的工作副本產生新的內容，並負責檢查使用者的輸入。
     *
     * @return 工作副本新的 version
     */
    @Transactional
    public int save(VersionKind kind, long revisionId, int version, CurrentUser me, UnaryOperator<JsonNode> edit) {
        Head head = require(kind, revisionId, true);
        requireDraft(kind, head);
        Checkout c = requireMine(kind, head, me);
        policy.requireEdit(me, data.get(kind).permission(), head.productIds());
        OptimisticLock.check(c.version() == version ? 1 : 0);
        JsonNode content = edit.apply(data.get(kind).refresh(revisionId, c.workingCopy()));
        OptimisticLock.check(mapper.saveWorkingCopy(c.id(), content, version));
        return version + 1;
    }

    @Transactional
    public CheckinResult checkin(VersionKind kind, long revisionId, String note, CurrentUser me) {
        VersionedData d = data.get(kind);
        d.lockForCheckin();
        Head head = require(kind, revisionId, true);
        Checkout c = requireMine(kind, head, me);
        requireDraft(kind, head);
        policy.requireEdit(me, d.permission(), head.productIds());
        JsonNode content = d.refresh(revisionId, c.workingCopy());
        mapper.deleteCheckout(c.id());
        if (mapper.sameContent(d.read(revisionId), content)) {
            record(kind, head, AuditAction.CHECKED_IN, null, Map.of("version", head.label()), null, me);
            return new CheckinResult(head.label(), false);
        }
        Map<String, Object> before = d.auditValues(head);
        d.apply(head, content, me);
        Head after = require(kind, revisionId, false);
        String text = Texts.orEmpty(note);
        mapper.insertIteration(kind, revisionId, after.iterationNo(), d.read(revisionId), text, me.id());
        before.put("version", head.label());
        Map<String, Object> values = d.auditValues(after);
        values.put("version", after.label());
        audit.recordChange(me.id(), AuditAction.CHECKED_IN, d.auditTarget(after), before, values, Texts.orNull(text));
        search.refresh(SearchKind.valueOf(kind.name()), head.subjectId());
        return new CheckinResult(after.label(), true);
    }

    @Transactional
    public void cancel(VersionKind kind, long revisionId, CurrentUser me) {
        Head head = require(kind, revisionId, true);
        Checkout c = requireMine(kind, head, me);
        mapper.deleteCheckout(c.id());
        record(kind, head, AuditAction.CHECKOUT_CANCELLED, null, Map.of("version", head.label()), null, me);
    }

    /** 放棄他人未入庫的修改，並通知原出庫者。 */
    @Transactional
    public void forceCancel(VersionKind kind, long revisionId, String reason, CurrentUser me) {
        Head head = require(kind, revisionId, true);
        Checkout c = mapper.findCheckout(kind, revisionId);
        if (c == null) {
            throw ApiException.conflict("not_checked_out", head.number() + " 已經在庫，請重新載入");
        }
        mapper.deleteCheckout(c.id());
        record(kind, head, AuditAction.CHECKOUT_FORCE_CANCELLED, Map.of("checkedOutBy", c.userName()),
                Map.of("version", head.label()), reason.strip(), me);
        if (c.userId() != me.id()) {
            notifications.send(List.of(c.userId()), NotificationType.CHECKOUT_CANCELLED, kind.name(), head.subjectId(),
                    me.displayName() + " 取消了你對 " + head.number() + " 的出庫，未入庫的修改沒有保留。原因：" + reason.strip());
        }
    }

    /** 刪除整筆資料前檢查：他人出庫中不可刪除。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNotHeldByOthers(VersionKind kind, long revisionId, CurrentUser me) {
        Checkout c = mapper.findCheckout(kind, revisionId);
        if (c != null && c.userId() != me.id()) {
            throw ApiException.conflict("checked_out", heldBy(require(kind, revisionId, false), c));
        }
    }

    // ---- 小版本 ----

    /** 新建立的版次以目前內容作為第一個小版本。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFirst(VersionKind kind, long revisionId, String note, long actorId) {
        Head head = require(kind, revisionId, false);
        mapper.insertIteration(kind, revisionId, head.iterationNo(), data.get(kind).read(revisionId), note, actorId);
        search.refresh(SearchKind.valueOf(kind.name()), head.subjectId());
    }

    /** 整批建立的 A 版，contents 以版次 id 為鍵。搜尋索引由呼叫者更新。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFirst(VersionKind kind, Map<Long, JsonNode> contents, String note, long actorId) {
        ArrayNode rows = JsonNodeFactory.instance.arrayNode();
        contents.forEach((id, content) -> rows.addObject().put("revisionId", id).set("content", content));
        mapper.insertFirstIterations(kind, rows, note, actorId);
    }

    @Transactional(readOnly = true)
    public List<Iteration> iterations(VersionKind kind, long subjectId) {
        return mapper.findIterations(kind, subjectId);
    }

    @Transactional(readOnly = true)
    public IterationComparison compare(VersionKind kind, long leftId, long rightId) {
        Snapshot left = requireSnapshot(kind, leftId);
        Snapshot right = requireSnapshot(kind, rightId);
        if (left.subjectId() != right.subjectId()) {
            throw ApiException.conflict("different_subject", "只能比對同一筆資料的版本");
        }
        VersionedData d = data.get(kind);
        return new IterationComparison(left.rev() + "." + left.iterationNo(), right.rev() + "." + right.iterationNo(),
                Comparison.of(d.describe(left.content()), d.describe(right.content())));
    }

    /** 指定版次最後入庫的內容，供跨模組比較。 */
    @Transactional(readOnly = true)
    public Description describe(VersionKind kind, long revisionId) {
        return data.get(kind).describe(data.get(kind).read(revisionId));
    }

    /** 將同一大版次先前的小版本載入工作副本；入庫後才成為新的小版本。 */
    @Transactional
    public void restore(VersionKind kind, long revisionId, long iterationId, CurrentUser me) {
        Snapshot s = requireSnapshot(kind, iterationId);
        if (s.revisionId() != revisionId) {
            throw ApiException.conflict("different_revision", "只能載入同一大版次的小版本");
        }
        Head head = require(kind, revisionId, true);
        Checkout c = requireMine(kind, head, me);
        policy.requireEdit(me, data.get(kind).permission(), head.productIds());
        OptimisticLock.check(mapper.saveWorkingCopy(c.id(), data.get(kind).refresh(revisionId, s.content()), c.version()));
    }

    // ---- 改版與發行，由變更單據呼叫 ----

    /** 不存在時回傳 null。 */
    @Transactional(readOnly = true)
    public Subject subject(VersionKind kind, long id) {
        SubjectRow s = mapper.findSubject(kind, id);
        if (s == null) {
            return null;
        }
        Head latest = require(kind, s.revisionId(), false);
        Checkout c = mapper.findCheckout(kind, s.revisionId());
        return new Subject(kind, latest, s.obsoleteFrom(), s.releasedId(), s.releasedRev(), s.releasedFrom(),
                c == null ? null : c.userId(), c == null ? null : heldBy(latest, c), s.formId(), s.formNumber());
    }

    /** 鎖定後讀取，同一筆資料的改版、出庫與占用依序執行。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Subject lockSubject(VersionKind kind, long id) {
        mapper.lockSubject(kind, id);
        return subject(kind, id);
    }

    public Permission permission(VersionKind kind) {
        return data.get(kind).permission();
    }

    /** 複製最新的已發行版次，建立下一個草稿版次。已有草稿時沿用。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long revise(VersionKind kind, long id, String formNumber, long actorId) {
        SubjectRow s = mapper.findSubject(kind, id);
        if (s.revisionId() != s.releasedId()) {
            return s.revisionId();
        }
        long revisionId = data.get(kind).insertNext(s.releasedId(), nextRev(s.releasedRev()), s.releasedSeq() + 1, actorId);
        recordFirst(kind, revisionId, "由 " + s.releasedRev() + " 版改版", actorId);
        Head head = require(kind, revisionId, false);
        record(kind, head, AuditAction.REVISED, null, Map.of("version", head.label()), formNumber, actorId);
        return revisionId;
    }

    /** A 至 Z 之後為 AA。 */
    static String nextRev(String rev) {
        char last = rev.charAt(rev.length() - 1);
        String prefix = rev.substring(0, rev.length() - 1);
        return last != 'Z' ? prefix + (char) (last + 1) : (prefix.isEmpty() ? "A" : nextRev(prefix)) + "A";
    }

    /** 刪除改版產生的草稿，包含自己未入庫的修改。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteDraft(VersionKind kind, long revisionId, String formNumber, Long actorId) {
        Head head = require(kind, revisionId, true);
        OptimisticLock.check(mapper.deleteRevision(kind, revisionId));
        record(kind, head, AuditAction.REVISION_DELETED, Map.of("version", head.label()), null, formNumber, actorId);
        search.refresh(SearchKind.valueOf(kind.name()), head.subjectId());
    }

    /** 送簽後改為審核中，退回後恢復為草稿。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void setInReview(VersionKind kind, long revisionId, boolean inReview) {
        Head head = require(kind, revisionId, true);
        OptimisticLock.check(mapper.updateStatus(kind, revisionId, inReview ? "IN_REVIEW" : "DRAFT"));
        search.refresh(SearchKind.valueOf(kind.name()), head.subjectId());
    }

    /** 送簽與發行時對內容的檢查，以料號或文件編號說明。 */
    @Transactional(readOnly = true)
    public List<FieldError> findSubmitProblems(VersionKind kind, long revisionId, boolean checkRequired) {
        return data.get(kind).findSubmitProblems(revisionId, checkRequired);
    }

    /** 與前一個已發行版次比對；沒有前一版時全部為新增。 */
    @Transactional(readOnly = true)
    public Comparison compareWithPrevious(VersionKind kind, long revisionId) {
        Long previous = mapper.findPrevious(kind, revisionId);
        return Comparison.of(previous == null ? null : describe(kind, previous), describe(kind, revisionId));
    }

    /** 前一個已發行版次，沒有時為 null。 */
    @Transactional(readOnly = true)
    public String previousRev(VersionKind kind, long revisionId) {
        Long previous = mapper.findPrevious(kind, revisionId);
        return previous == null ? null : require(kind, previous, false).rev();
    }

    /** 發行前包含小版本，例如 B.2。 */
    @Transactional(readOnly = true)
    public String label(VersionKind kind, long revisionId) {
        return require(kind, revisionId, false).label();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(VersionKind kind, long revisionId, LocalDate date, long formId, String formNumber, String note,
            Long actorId) {
        Head head = require(kind, revisionId, true);
        OptimisticLock.check(mapper.release(kind, revisionId, date, formId, note));
        mapper.markReleased(kind, revisionId);
        record(kind, head, AuditAction.RELEASED, null, Map.of("version", head.rev(), "effectiveFrom", date.toString()),
                formNumber, actorId);
        search.refresh(SearchKind.valueOf(kind.name()), head.subjectId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void obsolete(VersionKind kind, long id, LocalDate date, long formId, String formNumber, Long actorId) {
        Head head = lockSubject(kind, id).latest();
        OptimisticLock.check(mapper.obsolete(kind, id, date, formId));
        record(kind, head, AuditAction.OBSOLETED, null, Map.of("obsoleteFrom", date.toString()), formNumber, actorId);
        search.refresh(SearchKind.valueOf(kind.name()), id);
    }

    // ---- 共用 ----

    private Head require(VersionKind kind, long revisionId, boolean lock) {
        Head head = data.get(kind).find(revisionId, lock);
        if (head == null) {
            throw ApiException.notFound(kind.label() + "版次");
        }
        return head;
    }

    private Snapshot requireSnapshot(VersionKind kind, long id) {
        Snapshot s = mapper.findSnapshot(kind, id);
        if (s == null) {
            throw ApiException.notFound("小版本");
        }
        return s;
    }

    private Checkout requireMine(VersionKind kind, Head head, CurrentUser me) {
        Checkout c = mapper.findCheckout(kind, head.revisionId());
        if (c == null) {
            throw ApiException.conflict("not_checked_out", "請先將 " + head.number() + " 出庫。如果剛才還在編輯，出庫可能已被取消");
        }
        if (c.userId() != me.id()) {
            throw ApiException.conflict("checked_out", heldBy(head, c));
        }
        return c;
    }

    private String denied(VersionKind kind, Head head, CurrentUser me) {
        String state = notDraft(kind, head);
        return state != null ? state : policy.denied(me, data.get(kind).permission(), head.productIds());
    }

    private static void requireDraft(VersionKind kind, Head head) {
        String reason = notDraft(kind, head);
        if (reason != null) {
            throw ApiException.conflict("RELEASED".equals(head.status()) ? "revision_released" : "revision_in_review", reason);
        }
    }

    private static String notDraft(VersionKind kind, Head head) {
        return switch (head.status()) {
            case "IN_REVIEW" -> head.rev() + " 版正在審核，不能修改";
            case "RELEASED" -> head.rev() + " 版已發行，不能直接修改。請以 " + kind.changeForm()
                    + " 改版；與量產產品有關時，須先提出 ECR";
            default -> null;
        };
    }

    private static String heldBy(Head head, Checkout c) {
        return head.number() + " 由" + c.userName() + "出庫中";
    }

    private void record(VersionKind kind, Head head, AuditAction action, Map<String, ?> before, Map<String, ?> after,
            String reason, CurrentUser me) {
        record(kind, head, action, before, after, reason, Long.valueOf(me.id()));
    }

    private void record(VersionKind kind, Head head, AuditAction action, Map<String, ?> before, Map<String, ?> after,
            String reason, Long actorId) {
        audit.record(actorId, action, data.get(kind).auditTarget(head), before, after, reason);
    }
}
