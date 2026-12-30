package com.freeplm.document;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeService.AttributeField;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.NumberSequence;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.document.DocumentMapper.DocumentFilter;
import com.freeplm.document.DocumentMapper.DocumentInfo;
import com.freeplm.document.DocumentMapper.DocumentRow;
import com.freeplm.document.DocumentMapper.DocumentState;
import com.freeplm.document.DocumentMapper.HeadRow;
import com.freeplm.document.DocumentMapper.LinkedPart;
import com.freeplm.document.DocumentMapper.PartDocument;
import com.freeplm.document.DocumentMapper.RevisionRow;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.part.PartScopeValidator;
import com.freeplm.part.PartScopeValidator.PartScopeRef;
import com.freeplm.storage.StoredFiles;
import com.freeplm.storage.StoredFiles.Content;
import com.freeplm.storage.StoredFiles.StoredFile;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Status;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** 文件的建立、查詢、檔案與零件關聯。 */
@Service
class DocumentService {

    /**
     * content 與 files 為指定版次的內容；出庫者查看最新版次時為工作副本。revisions 由新到舊。
     * canLink 代表可以維護關聯零件，不需要出庫。
     */
    record DocumentDetail(DocumentInfo document, List<RevisionRow> revisions, long revisionId, DocumentData content,
            List<StoredFile> files, List<LinkedPart> parts, Status checkout, List<AttributeField> attributes,
            boolean canLink) {
    }

    /** 上傳或移除檔案後的工作副本。 */
    record SavedFiles(int version, List<StoredFile> files) {
    }

    private final DocumentMapper mapper;
    private final DocumentVersionData data;
    private final VersionService versions;
    private final AttributeService attributes;
    private final StoredFiles files;
    private final PartScopeValidator scopes;
    private final EditScopePolicy policy;
    private final NumberSequence numbers;
    private final AuditService audit;

    DocumentService(DocumentMapper mapper, DocumentVersionData data, VersionService versions, AttributeService attributes,
            StoredFiles files, PartScopeValidator scopes, EditScopePolicy policy, NumberSequence numbers,
            AuditService audit) {
        this.mapper = mapper;
        this.data = data;
        this.versions = versions;
        this.attributes = attributes;
        this.files = files;
        this.scopes = scopes;
        this.policy = policy;
        this.numbers = numbers;
        this.audit = audit;
    }

    // ---- 查詢 ----

    @Transactional(readOnly = true)
    public PageResult<DocumentRow> find(DocumentFilter filter, PageQuery page) {
        LocalDate today = BusinessDate.today();
        DocumentFilter f = new DocumentFilter(Texts.orNull(filter.keyword()), filter.type(), Texts.orNull(filter.state()),
                filter.checkedOut(), filter.partId(), filter.productId());
        return PageResult.of(mapper.find(f, today, page.size(), page.offset()), mapper.count(f, today), page);
    }

    /** revisionId 省略時為最新版次。 */
    @Transactional(readOnly = true)
    public DocumentDetail get(long id, Long revisionId, CurrentUser me) {
        DocumentInfo document = require(id);
        LocalDate today = BusinessDate.today();
        List<RevisionRow> revisions = mapper.findRevisions(id, today);
        long latest = revisions.get(0).id();
        long selected = revisionId == null ? latest : revisionId;
        if (revisions.stream().noneMatch(r -> r.id() == selected)) {
            throw ApiException.notFound("文件版次");
        }
        Status checkout = versions.status(VersionKind.DOCUMENT, latest, me);
        DocumentData content = selected == latest && checkout.workingCopy() != null ? data.parse(checkout.workingCopy())
                : data.load(selected);
        return new DocumentDetail(document, revisions, selected, content, files.find(content.files()),
                mapper.findParts(id, today), checkout,
                attributes.fields(AttributeTarget.DOCUMENT, null, List.of(content.attributes())),
                policy.canEdit(me, Permission.DOCUMENT_EDIT, mapper.findProductIds(id)));
    }

    @Transactional(readOnly = true)
    public List<PartDocument> findByPart(long partId) {
        if (scopes.find(List.of(partId)).isEmpty()) {
            throw ApiException.notFound("零件");
        }
        return mapper.findByPart(partId, BusinessDate.today());
    }

    // ---- 建立與編輯 ----

    @Transactional
    public DocumentDetail create(DocumentType type, String name, CurrentUser me) {
        policy.requireEdit(me, Permission.DOCUMENT_EDIT, List.of());
        String number;
        do {
            number = "DOC-%04d".formatted(numbers.next("DOCUMENT"));
        } while (mapper.numberExists(number));
        long id = mapper.insertDocument(number, type, me.id());
        long revisionId = mapper.insertFirstRevision(id, name.strip(), me.id());
        versions.recordFirst(VersionKind.DOCUMENT, revisionId, "建立", me.id());
        audit.record(me.id(), AuditAction.CREATE, DocumentVersionData.target(id, number), null,
                Map.of("documentNumber", number, "name", name.strip(), "type", type.label(), "version", "A.1"), null);
        return get(id, null, me);
    }

    /** 儲存出庫者的工作副本，檔案另外以 {@link #addFile} 與 {@link #removeFile} 修改。 */
    @Transactional
    public int saveWorkingCopy(long id, DocumentType type, String name, Map<Long, String> values, int version,
            CurrentUser me) {
        long revisionId = latest(id);
        return versions.save(VersionKind.DOCUMENT, revisionId, version, me, json -> {
            DocumentData current = data.parse(json);
            DocumentData changed = new DocumentData(type, name,
                    attributes.merge(AttributeTarget.DOCUMENT, null, values, current.attributes()), current.files());
            data.requireType(id, revisionId, changed);
            return data.toJson(changed);
        });
    }

    @Transactional
    public SavedFiles addFile(long id, MultipartFile file, int version, CurrentUser me) {
        return editFiles(id, version, me, current -> {
            StoredFile added = files.upload(file, me.id());
            if (files.find(current).stream().anyMatch(f -> f.name().equalsIgnoreCase(added.name()))) {
                throw ApiException.invalid("file", "duplicate_file", "已有「" + added.name() + "」，要更換請先移除原本的檔案");
            }
            List<Long> changed = new ArrayList<>(current);
            changed.add(added.id());
            return changed;
        });
    }

    @Transactional
    public SavedFiles removeFile(long id, long fileId, int version, CurrentUser me) {
        return editFiles(id, version, me, current -> {
            if (!current.contains(fileId)) {
                throw ApiException.notFound("檔案");
            }
            return current.stream().filter(f -> f != fileId).toList();
        });
    }

    private SavedFiles editFiles(long id, int version, CurrentUser me, Function<List<Long>, List<Long>> edit) {
        List<Long> result = new ArrayList<>();
        int saved = versions.save(VersionKind.DOCUMENT, latest(id), version, me, json -> {
            DocumentData current = data.parse(json);
            result.addAll(edit.apply(current.files()));
            return data.toJson(current.withFiles(result));
        });
        return new SavedFiles(saved, files.find(result));
    }

    // ---- 關聯零件 ----

    @Transactional
    public void linkPart(long id, long partId, CurrentUser me) {
        changeParts(id, partId, me, () -> mapper.insertPart(id, partId, me.id()));
    }

    @Transactional
    public void unlinkPart(long id, long partId, CurrentUser me) {
        changeParts(id, partId, me, () -> {
            if (mapper.deletePart(id, partId) == 0) {
                throw ApiException.notFound("關聯零件");
            }
        });
    }

    /** 文件目前的歸屬與零件的歸屬都必須可以編輯，避免以調整關聯繞過團隊限制。 */
    private void changeParts(long id, long partId, CurrentUser me, Runnable change) {
        mapper.lockDocument(id);
        DocumentInfo document = require(id);
        PartScopeRef part = scopes.find(List.of(partId)).get(partId);
        if (part == null) {
            throw ApiException.invalid("partId", "part_not_found", "選擇的零件不存在");
        }
        policy.requireEdit(me, Permission.DOCUMENT_EDIT, mapper.findProductIds(id));
        policy.requireEdit(me, Permission.DOCUMENT_EDIT, part.productIds());
        List<String> before = partNumbers(id);
        change.run();
        audit.recordUpdate(me.id(), DocumentVersionData.target(id, document.documentNumber()), Map.of("parts", before),
                Map.of("parts", partNumbers(id)));
    }

    private List<String> partNumbers(long id) {
        return mapper.findParts(id, BusinessDate.today()).stream().map(LinkedPart::partNumber).toList();
    }

    // ---- 下載 ----

    /**
     * 開啟已入庫的檔案；出庫者也能開啟自己尚未入庫的檔案。下載非現行版次時須先確認。
     *
     * @param preview 在瀏覽器顯示，只適用 PDF 與圖片
     */
    @Transactional
    public Content open(long revisionId, long fileId, boolean preview, boolean confirmed, CurrentUser me) {
        HeadRow head = mapper.findHead(revisionId);
        if (head == null) {
            throw ApiException.notFound("檔案");
        }
        boolean saved = mapper.findFileIds(revisionId).contains(fileId);
        if (!saved) {
            Status checkout = versions.status(VersionKind.DOCUMENT, revisionId, me);
            if (checkout.workingCopy() == null || !data.parse(checkout.workingCopy()).files().contains(fileId)) {
                throw ApiException.notFound("檔案");
            }
        }
        StoredFile file = files.find(List.of(fileId)).get(0);
        if (preview && !file.previewable()) {
            throw ApiException.conflict("not_previewable", "只有 PDF 與圖片可以預覽，其他檔案請下載後開啟");
        }
        boolean released = "RELEASED".equals(head.status());
        String version = released ? head.rev() : head.rev() + "." + head.iterationNo();
        if (!preview && !confirmed) {
            requireCurrent(head, revisionId, version);
        }
        audit.record(me.id(), preview ? AuditAction.FILE_PREVIEWED : AuditAction.FILE_DOWNLOADED,
                DocumentVersionData.target(head.documentId(), head.documentNumber()), null,
                Map.of("version", saved ? version : version + "（未入庫）", "fileName", file.name()), null);
        return files.open(fileId);
    }

    private void requireCurrent(HeadRow head, long revisionId, String version) {
        LocalDate today = BusinessDate.today();
        DocumentState state = mapper.findRevisions(head.documentId(), today).stream().filter(r -> r.id() == revisionId)
                .findFirst().orElseThrow().state();
        String reason = require(head.documentId()).obsolete() ? "文件已停用" : switch (state) {
            case DRAFT, IN_REVIEW -> version + " 尚未發行";
            case PENDING -> version + " 版尚未生效";
            case SUPERSEDED -> version + " 版已被新版取代";
            case CURRENT -> null;
        };
        if (reason != null) {
            throw new ApiException(HttpStatus.CONFLICT, "not_current", reason + "，這不是現行版次", List.of());
        }
    }

    // ---- 共用 ----

    private long latest(long id) {
        require(id);
        return mapper.findRevisions(id, BusinessDate.today()).get(0).id();
    }

    private DocumentInfo require(long id) {
        DocumentInfo document = mapper.findDocument(id, BusinessDate.today());
        if (document == null) {
            throw ApiException.notFound("文件");
        }
        return document;
    }
}
