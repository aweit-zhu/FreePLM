package com.freeplm.form;

import com.freeplm.common.ApiException;
import com.freeplm.form.FormAttributes.FieldValue;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormMapper.FormRow;
import com.freeplm.form.FormTypeMapper.TypeRow;
import com.freeplm.lifecycle.TeamSubject;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 供其他模組讀取單據與單據類型。 */
@Service
public class FormReader {

    /** config 為開立時的設定。 */
    public record FormInfo(long id, String formNumber, long typeId, String typeCode, String typeName, String title,
            StateCategory category, String stateLabel, long ownerId, String ownerName, TeamSubject team, String teamLabel,
            JsonNode attributes, FormConfig config) {
    }

    /** config 為使用中的設定；尚未發布時為草稿。 */
    public record TypeInfo(long id, String code, String name, boolean active, boolean published, FormConfig config) {
    }

    /** text 為顯示文字，沒有填寫時為 null。 */
    public record AttributeText(String key, String label, String text) {
    }

    private final FormMapper mapper;
    private final FormTypeMapper typeMapper;
    private final FormTypeService types;
    private final FormAttributes attributes;
    private final FormContents contents;
    private final JsonMapper json;

    FormReader(FormMapper mapper, FormTypeMapper typeMapper, FormTypeService types, FormAttributes attributes,
            FormContents contents, JsonMapper json) {
        this.mapper = mapper;
        this.typeMapper = typeMapper;
        this.types = types;
        this.attributes = attributes;
        this.contents = contents;
        this.json = json;
    }

    public FormInfo get(long id) {
        FormRow f = mapper.findForm(id);
        if (f == null) {
            throw ApiException.notFound("單據");
        }
        return new FormInfo(f.id(), f.formNumber(), f.typeId(), f.typeCode(), f.typeName(), f.title(), f.category(),
                f.stateLabel(), f.ownerId(), f.ownerName(), f.team(), f.teamCode() + " " + f.teamName(), contents.read(f),
                types.config(f.typeVersionId()));
    }

    /** 鎖定後讀取，同一張單據的異動依序執行。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public FormInfo lock(long id) {
        mapper.lock(id);
        return get(id);
    }

    public List<AttributeText> describe(FormInfo form) {
        List<Field> fields = form.config().fields();
        Map<String, FieldValue> values = attributes.describe(fields, List.of(form.attributes())).get(0);
        return fields.stream().filter(Field::input).map(f -> {
            FieldValue v = values.get(f.key());
            return new AttributeText(f.key(), f.label(), v == null ? null : v.text());
        }).toList();
    }

    public List<TypeInfo> types() {
        return typeMapper.findTypes().stream().map(this::view).toList();
    }

    /** 鎖定後讀取，單據類型與簽核流程的發布依序執行。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TypeInfo lockType(long id) {
        if (typeMapper.lockType(id) == null) {
            throw ApiException.notFound("單據類型");
        }
        return view(typeMapper.findType(id));
    }

    private TypeInfo view(TypeRow t) {
        boolean published = t.activeVersionId() != null;
        FormConfig config = published ? types.config(t.activeVersionId()) : json.treeToValue(t.draft(), FormConfig.class);
        return new TypeInfo(t.id(), t.code(), config.name(), t.active(), published, config);
    }
}
