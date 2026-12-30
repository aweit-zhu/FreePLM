package com.freeplm.document;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.document.DocumentMapper.ContentRow;
import com.freeplm.document.DocumentMapper.HeadRow;
import com.freeplm.storage.StoredFiles;
import com.freeplm.storage.StoredFiles.StoredFile;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionedData;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 文件的出庫與入庫內容。改版時只複製檔案的關聯，不複製實體檔案。 */
@Component
class DocumentVersionData implements VersionedData {

    private final DocumentMapper mapper;
    private final AttributeService attributes;
    private final StoredFiles files;
    private final JsonMapper json;

    DocumentVersionData(DocumentMapper mapper, AttributeService attributes, StoredFiles files, JsonMapper json) {
        this.mapper = mapper;
        this.attributes = attributes;
        this.files = files;
        this.json = json;
    }

    @Override
    public VersionKind kind() {
        return VersionKind.DOCUMENT;
    }

    @Override
    public Permission permission() {
        return Permission.DOCUMENT_EDIT;
    }

    /** 文件的檢查只涉及自己，鎖定主檔即可。 */
    @Override
    public void lockForCheckin() {
    }

    @Override
    public Head find(long revisionId, boolean lock) {
        if (lock) {
            mapper.lockDocumentOfRevision(revisionId);
        }
        HeadRow r = mapper.findHead(revisionId);
        return r == null ? null : new Head(revisionId, r.documentId(), r.documentNumber(), r.rev(), r.iterationNo(),
                r.status(), mapper.findProductIds(r.documentId()));
    }

    @Override
    public JsonNode read(long revisionId) {
        return toJson(load(revisionId));
    }

    DocumentData load(long revisionId) {
        ContentRow c = mapper.findContent(revisionId);
        return new DocumentData(c.type(), c.name(), c.attributes(), mapper.findFileIds(revisionId));
    }

    /** 發行後類型固定在主檔。 */
    @Override
    public JsonNode refresh(long revisionId, JsonNode working) {
        if (!mapper.everReleased(mapper.findHead(revisionId).documentId())) {
            return working;
        }
        return toJson(parse(working).withType(mapper.findContent(revisionId).type()));
    }

    @Override
    public void apply(Head head, JsonNode content, CurrentUser me) {
        DocumentData data = parse(content);
        requireType(head.subjectId(), head.revisionId(), data);
        mapper.updateType(head.subjectId(), data.type());
        OptimisticLock.check(mapper.updateRevision(head.revisionId(), data, me.id()));
        mapper.deleteFiles(head.revisionId());
        for (int i = 0; i < data.files().size(); i++) {
            mapper.insertFile(head.revisionId(), data.files().get(i), i + 1);
        }
    }

    void requireType(long documentId, long revisionId, DocumentData data) {
        if (data.type() != mapper.findContent(revisionId).type() && mapper.everReleased(documentId)) {
            throw ApiException.invalid("type", "type_fixed", "文件發行後不能變更類型");
        }
    }

    // ---- 比對與稽核 ----

    @Override
    public Description describe(JsonNode content) {
        DocumentData d = parse(content);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("名稱", d.name());
        fields.put("類型", d.type().label());
        fields.putAll(attributes.describe(AttributeTarget.DOCUMENT, d.attributes()));
        return new Description(fields, files.find(d.files()).stream().map(DocumentVersionData::describe).toList());
    }

    /** 以檔名對應前後；同名但內容不同時，識別碼會不同。 */
    private static Item describe(StoredFile f) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("大小", "%,d 位元組".formatted(f.size()));
        fields.put("內容識別碼", f.sha256().substring(0, 12));
        return new Item(f.name().toLowerCase(Locale.ROOT), f.name(), fields);
    }

    @Override
    public AuditService.Target auditTarget(Head head) {
        return target(head.subjectId(), head.number());
    }

    static AuditService.Target target(long id, String number) {
        return new AuditService.Target(AuditSubject.DOCUMENT, id, number);
    }

    @Override
    public Map<String, Object> auditValues(Head head) {
        DocumentData d = load(head.revisionId());
        List<String> names = files.find(d.files()).stream()
                .map(f -> f.name() + "（" + f.sha256().substring(0, 12) + "）").toList();
        return new HashMap<>(Map.of("documentNumber", head.number(), "name", d.name(), "type", d.type().label(),
                "attributes", attributes.describe(AttributeTarget.DOCUMENT, d.attributes()), "files", names));
    }

    DocumentData parse(JsonNode content) {
        return json.treeToValue(content, DocumentData.class);
    }

    JsonNode toJson(DocumentData data) {
        return json.valueToTree(data);
    }
}
