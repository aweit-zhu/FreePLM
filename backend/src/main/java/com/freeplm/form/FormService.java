package com.freeplm.form;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.PermissionHolders;
import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.dashboard.WorkSource;
import com.freeplm.common.NumberSequence;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.form.FormAttributes.FieldValue;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormConfig.State;
import com.freeplm.form.FormMapper.AttachmentRow;
import com.freeplm.form.FormMapper.Comment;
import com.freeplm.form.FormMapper.FormFilter;
import com.freeplm.form.FormMapper.FormRow;
import com.freeplm.form.FormMapper.PersonRow;
import com.freeplm.form.FormTypeMapper.TypeRow;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import com.freeplm.storage.StoredFiles;
import com.freeplm.storage.StoredFiles.Content;
import com.freeplm.storage.StoredFiles.StoredFile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 所有單據共用的建立、編輯、取消、移交、附件與留言。 */
@Service
class FormService implements UnfinishedWorkProvider, FormDrafts, WorkSource {

    /** 不含屬性原始內容。 */
    record FormSummary(long id, String formNumber, long typeId, String typeCode, String typeName, String title,
            String stateCode, String stateLabel, StateCategory category, long ownerId, String ownerName, boolean ownerActive,
            Long productId, Long projectId, String teamCode, String teamName, String cancelReason, String urgency,
            LocalDate effectiveDate, Instant createdAt, Instant updatedAt, Instant closedAt, int version) {

        static FormSummary of(FormRow f) {
            return new FormSummary(f.id(), f.formNumber(), f.typeId(), f.typeCode(), f.typeName(), f.title(), f.stateCode(),
                    f.stateLabel(), f.category(), f.ownerId(), f.ownerName(), f.ownerActive(), f.productId(), f.projectId(),
                    f.teamCode(), f.teamName(), f.cancelReason(), f.urgency(), f.effectiveDate(), f.createdAt(), f.updatedAt(), f.closedAt(), f.version());
        }
    }

    /** values 只包含設為可查詢的屬性。 */
    record FormListRow(FormSummary form, Map<String, FieldValue> values) {
    }

    /** fieldKey 為附件屬性的代碼，空值為一般附件。 */
    record Attachment(String fieldKey, StoredFile file) {
    }

    /** fields 為開立時的設定。manualStates 為目前可以手動切換的狀態。 */
    record FormDetail(FormSummary form, List<Field> fields, Map<String, FieldValue> values, List<Attachment> attachments,
            boolean canEdit, boolean canCancel, List<State> manualStates) {
    }

    record FormInput(String title, Long productId, Long projectId, Map<String, String> attributes) {
    }

    private final FormMapper mapper;
    private final FormTypeService types;
    private final FormAttributes attributes;
    private final FormContents contents;
    private final FormLifecycle lifecycle;
    private final TeamService teams;
    private final PermissionHolders holders;
    private final FormApprovals approvals;
    private final StoredFiles files;
    private final NumberSequence numbers;
    private final AuditService audit;
    private final SearchIndex search;
    private final NotificationService notifications;

    FormService(FormMapper mapper, FormTypeService types, FormAttributes attributes, FormContents contents,
            FormLifecycle lifecycle, TeamService teams, PermissionHolders holders, FormApprovals approvals, StoredFiles files,
            NumberSequence numbers, AuditService audit, SearchIndex search, NotificationService notifications) {
        this.mapper = mapper;
        this.types = types;
        this.attributes = attributes;
        this.contents = contents;
        this.lifecycle = lifecycle;
        this.teams = teams;
        this.holders = holders;
        this.approvals = approvals;
        this.files = files;
        this.numbers = numbers;
        this.audit = audit;
        this.search = search;
        this.notifications = notifications;
    }

    // ---- 查詢 ----

    @Transactional(readOnly = true)
    public PageResult<FormListRow> find(FormFilter filter, PageQuery page) {
        FormFilter f = new FormFilter(Texts.orNull(filter.keyword()), filter.typeId(), filter.category(),
                Texts.orNull(filter.state()), filter.ownerId(), filter.productId(), filter.projectId(),
                filter.affectedProductId(), Texts.orNull(filter.item()), Texts.orNull(filter.urgency()), filter.effectiveFrom(),
                filter.effectiveTo(), filter.relatedProductId(), filter.relatedProjectId(), filter.open());
        LocalDate today = BusinessDate.today();
        List<FormRow> rows = mapper.find(f, today, page.size(), page.offset());
        Map<Long, Map<String, FieldValue>> values = new HashMap<>();
        rows.stream().collect(Collectors.groupingBy(FormRow::typeVersionId)).forEach((versionId, forms) -> {
            List<Field> fields = types.config(versionId).fields().stream().filter(Field::searchable).toList();
            var described = attributes.describe(fields, forms.stream().map(FormRow::attributes).toList());
            for (int i = 0; i < forms.size(); i++) {
                values.put(forms.get(i).id(), described.get(i));
            }
        });
        return PageResult.of(rows.stream().map(r -> new FormListRow(FormSummary.of(r), values.get(r.id()))).toList(),
                mapper.count(f, today), page);
    }

    @Transactional(readOnly = true)
    public FormDetail get(long id, CurrentUser me) {
        FormRow form = require(id);
        FormConfig config = types.config(form.typeVersionId());
        boolean owner = form.ownerId() == me.id();
        return new FormDetail(FormSummary.of(form), config.fields(),
                attributes.describe(config.fields(), List.of(contents.read(form))).get(0), attachments(id),
                owner && form.category() == StateCategory.DRAFT,
                owner && config.transitions().stream()
                        .anyMatch(t -> t.event() == FormEvent.CANCEL && t.from().equals(form.stateCode())),
                config.transitions().stream()
                        .filter(t -> t.event() == FormEvent.MANUAL && t.from().equals(form.stateCode())
                                && teams.hasRole(form.team(), me.id(), t.teamRoleId()))
                        .map(t -> config.state(t.to())).toList());
    }

    private List<Attachment> attachments(long id) {
        List<AttachmentRow> rows = mapper.findAttachments(id);
        Map<Long, StoredFile> found = files.find(rows.stream().map(AttachmentRow::fileId).toList()).stream()
                .collect(Collectors.toMap(StoredFile::id, Function.identity()));
        return rows.stream().map(r -> new Attachment(r.fieldKey(), found.get(r.fileId()))).toList();
    }

    // ---- 建立與編輯 ----

    @Transactional
    public FormDetail create(long typeId, FormInput input, CurrentUser me) {
        return get(insert(types.requireCreatable(typeId, me), input, me), me);
    }

    @Override
    @Transactional
    public long create(String typeCode, String title, TeamSubject team, Map<String, String> attributes, CurrentUser me) {
        return insert(types.requireCreatable(types.idOf(typeCode), me),
                new FormInput(title, team.productId(), team.projectId(), attributes), me);
    }

    @Override
    @Transactional
    public long createForTeam(String typeCode, String title, TeamSubject team, CurrentUser me) {
        return insert(types.requireAvailable(types.idOf(typeCode)),
                new FormInput(title, team.productId(), team.projectId(), Map.of()), me);
    }

    @Override
    @Transactional(readOnly = true)
    public String denied(String typeCode, CurrentUser me) {
        try {
            types.requireCreatable(types.idOf(typeCode), me);
            return null;
        } catch (ApiException e) {
            return e.getMessage();
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Long creatable(String typeCode, CurrentUser me) {
        return denied(typeCode, me) == null ? types.idOf(typeCode) : null;
    }

    private long insert(TypeRow type, FormInput input, CurrentUser me) {
        FormConfig config = types.config(type.activeVersionId());
        List<FieldError> errors = new ArrayList<>();
        TeamSubject team = team(input, null, errors);
        ObjectNode values = attributes.merge(config, input.attributes(), JsonNodeFactory.instance.objectNode(), errors);
        requireValid(errors);
        String number = nextNumber(type.id(), config, BusinessDate.today());
        long id = mapper.insert(number, type.activeVersionId(), input.title().strip(), config.initialState().code(), team,
                FormContents.stored(config, values), me.id());
        contents.saveLocked(id, type.code(), config, values);
        FormRow created = require(id);
        audit.record(me.id(), AuditAction.CREATE, FormLifecycle.target(created), null, snapshot(created, config), null);
        search.refresh(SearchKind.FORM, id);
        return id;
    }

    /** 編號規則調整後，新的格式可能產生已使用過的編號，因此略過。 */
    String nextNumber(long typeId, FormConfig config, LocalDate date) {
        String key = "FORM:" + typeId + ":" + NumberPattern.period(config.numberReset(), date);
        String number;
        do {
            number = NumberPattern.format(config.numberPattern(), date, numbers.next(key));
        } while (mapper.numberExists(number));
        return number;
    }

    @Transactional
    public FormDetail update(long id, FormInput input, int version, CurrentUser me) {
        FormRow before = requireEditable(id, me);
        FormConfig config = types.config(before.typeVersionId());
        Map<String, Object> old = snapshot(before, config);
        List<FieldError> errors = new ArrayList<>();
        TeamSubject team = team(input, before.team(), errors);
        ObjectNode values = attributes.merge(config, input.attributes(), contents.read(before), errors);
        requireValid(errors);
        OptimisticLock.check(mapper.update(id, input.title().strip(), team, FormContents.stored(config, values), version,
                me.id()));
        contents.saveLocked(id, before.typeCode(), config, values);
        FormRow after = require(id);
        audit.recordUpdate(me.id(), FormLifecycle.target(after), old, snapshot(after, config));
        search.refresh(SearchKind.FORM, id);
        return get(id, me);
    }

    /** 負責的產品或專案恰填一個。已結案或已取消的專案不能選用，但編輯時可以維持原本的選擇。 */
    private TeamSubject team(FormInput input, TeamSubject current, List<FieldError> errors) {
        if ((input.productId() == null) == (input.projectId() == null)) {
            errors.add(new FieldError("team", "team_required", "請選擇一個負責的產品或專案"));
            return null;
        }
        TeamSubject team = new TeamSubject(input.productId(), input.projectId());
        if (team.equals(current)) {
            return team;
        }
        if (input.productId() != null) {
            if (!mapper.productExists(input.productId())) {
                errors.add(new FieldError("team", "product_not_found", "選擇的產品不存在"));
            }
        } else {
            String state = mapper.lockProjectState(input.projectId());
            if (state == null) {
                errors.add(new FieldError("team", "project_not_found", "選擇的專案不存在"));
            } else if (state.equals("CLOSED") || state.equals("CANCELLED")) {
                errors.add(new FieldError("team", "project_closed", "已結案或已取消的專案不能負責新單據"));
            }
        }
        return team;
    }

    // ---- 狀態與移交 ----

    @Transactional
    public FormDetail cancel(long id, String reason, CurrentUser me) {
        requireOwner(lock(id), me);
        lifecycle.fire(id, FormEvent.CANCEL, null, me.id(), reason.strip());
        return get(id, me);
    }

    @Transactional
    public FormDetail changeState(long id, String toState, CurrentUser me) {
        FormRow form = lock(id);
        FormConfig config = types.config(form.typeVersionId());
        boolean denied = config.transitions().stream()
                .filter(t -> t.event() == FormEvent.MANUAL && t.from().equals(form.stateCode()) && t.to().equals(toState))
                .anyMatch(t -> !teams.hasRole(form.team(), me.id(), t.teamRoleId()));
        if (denied) {
            throw ApiException.forbidden("team_role_required", "只有負責團隊中指定角色的成員可以執行這個切換");
        }
        lifecycle.fire(id, FormEvent.MANUAL, toState, me.id(), null);
        return get(id, me);
    }

    /** 將未結束的單據移交給另一位可以建立這種單據的人員。 */
    @Transactional
    public FormDetail transfer(long id, long userId, String reason, CurrentUser me) {
        FormRow form = lock(id);
        if (form.category().closed()) {
            throw ApiException.conflict("form_closed", "「" + form.stateLabel() + "」的單據已結束，不能移交");
        }
        PersonRow person = mapper.findPerson(userId);
        if (person == null || !person.active()) {
            throw ApiException.invalid("userId", "user_unavailable", "這位人員不存在或已停用");
        }
        if (userId == form.ownerId()) {
            throw ApiException.invalid("userId", "same_owner", person.displayName() + " 已經是申請人");
        }
        String permission = types.createPermission(form.typeId());
        boolean allowed = permission != null ? holders.holds(userId, permission)
                : contents.extensions(form.typeCode()).stream().anyMatch(e -> e.allowsOwner(id, userId));
        if (!allowed) {
            throw ApiException.invalid("userId", "permission_required", person.displayName() + " 沒有建立這種單據的權限");
        }
        approvals.checkTransfer(id, userId);
        mapper.updateOwner(id, userId, me.id());
        audit.record(me.id(), AuditAction.FORM_TRANSFERRED, FormLifecycle.target(form), Map.of("owner", form.ownerName()),
                Map.of("owner", person.displayName()), reason.strip());
        return get(id, me);
    }

    @Override
    public List<UnfinishedWork> findByUser(long userId) {
        return mapper.findOpenByOwner(userId).stream()
                .map(f -> new UnfinishedWork("進行中單據", f.formNumber() + " " + f.title() + "（" + f.stateLabel() + "）")).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkItem> findWork(long userId, LocalDate today) {
        FormFilter mine = new FormFilter(null, null, null, null, userId, null, null, null, null, null, null, null, null, null, true);
        return mapper.find(mine, today, Integer.MAX_VALUE, 0).stream().map(f -> new WorkItem(Kind.FORM, "FORM", f.id(), f.formNumber(),
                f.title(), f.stateLabel(), null, false, f.createdAt())).toList();
    }

    // ---- 附件與留言 ----

    /** fieldKey 為附件屬性的代碼，省略時為一般附件。 */
    @Transactional
    public List<Attachment> addAttachment(long id, String fieldKey, MultipartFile file, CurrentUser me) {
        FormRow form = requireEditable(id, me);
        if (fieldKey != null && types.config(form.typeVersionId()).fields().stream()
                .noneMatch(f -> f.key().equals(fieldKey) && f.dataType() == FieldType.ATTACHMENT)) {
            throw ApiException.invalid("fieldKey", "unknown_field", "這種單據沒有這個附件屬性");
        }
        return changeAttachments(form, me, () -> mapper.insertAttachment(id, files.upload(file, me.id()).id(), fieldKey));
    }

    @Transactional
    public List<Attachment> removeAttachment(long id, long fileId, CurrentUser me) {
        return changeAttachments(requireEditable(id, me), me, () -> {
            if (mapper.deleteAttachment(id, fileId) == 0) {
                throw ApiException.notFound("附件");
            }
        });
    }

    private List<Attachment> changeAttachments(FormRow form, CurrentUser me, Runnable change) {
        List<String> before = attachments(form.id()).stream().map(a -> a.file().name()).toList();
        change.run();
        List<Attachment> after = attachments(form.id());
        audit.recordUpdate(me.id(), FormLifecycle.target(form), Map.of("attachments", before),
                Map.of("attachments", after.stream().map(a -> a.file().name()).toList()));
        search.refresh(SearchKind.FORM, form.id());
        return after;
    }

    /** @param preview 在瀏覽器顯示，只適用 PDF 與圖片 */
    @Transactional
    public Content open(long id, long fileId, boolean preview, CurrentUser me) {
        FormRow form = require(id);
        StoredFile file = attachments(id).stream().map(Attachment::file).filter(f -> f.id() == fileId).findFirst()
                .orElseThrow(() -> ApiException.notFound("附件"));
        if (preview && !file.previewable()) {
            throw ApiException.conflict("not_previewable", "只有 PDF 與圖片可以預覽，其他檔案請下載後開啟");
        }
        audit.record(me.id(), preview ? AuditAction.FILE_PREVIEWED : AuditAction.FILE_DOWNLOADED, FormLifecycle.target(form),
                null, Map.of("fileName", file.name()), null);
        return files.open(fileId);
    }

    @Transactional(readOnly = true)
    public List<Comment> comments(long id) {
        require(id);
        return mapper.findComments(id);
    }

    /** 留言不影響單據狀態，任何狀態都可以留言。 */
    @Transactional
    public List<Comment> comment(long id, String body, CurrentUser me) {
        FormRow form = require(id);
        String text = body.strip();
        mapper.insertComment(id, me.id(), text);
        notifications.send(mapper.findCommentRecipients(id, me.id()), NotificationType.FORM_COMMENTED, "FORM", id,
                me.displayName() + " 在 " + form.formNumber() + " 留言：" + (text.length() > 100 ? text.substring(0, 100) + "…" : text));
        return mapper.findComments(id);
    }

    // ---- 共用 ----

    private FormRow require(long id) {
        FormRow form = mapper.findForm(id);
        if (form == null) {
            throw ApiException.notFound("單據");
        }
        return form;
    }

    private FormRow lock(long id) {
        mapper.lock(id);
        return require(id);
    }

    private static void requireOwner(FormRow form, CurrentUser me) {
        if (form.ownerId() != me.id()) {
            throw ApiException.forbidden("not_owner", "只有申請人 " + form.ownerName() + " 可以執行這個操作");
        }
    }

    private FormRow requireEditable(long id, CurrentUser me) {
        FormRow form = lock(id);
        requireOwner(form, me);
        if (form.category() != StateCategory.DRAFT) {
            throw ApiException.conflict("not_editable", "「" + form.stateLabel() + "」的單據不能修改"
                    + (form.category() == StateCategory.IN_REVIEW ? "，可以先撤回" : ""));
        }
        return form;
    }

    private static void requireValid(List<FieldError> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, errors.get(0).code(), errors.get(0).message(), errors);
        }
    }

    private Map<String, Object> snapshot(FormRow f, FormConfig config) {
        return Map.of("formNumber", f.formNumber(), "formType", f.typeName(), "title", f.title(), "team",
                f.teamCode() + " " + f.teamName(), "attributes", attributes.snapshot(config, contents.read(f)));
    }
}
