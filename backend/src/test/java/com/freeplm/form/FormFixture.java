package com.freeplm.form;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.part.PartFixture;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/** 單據測試共用的操作。這裡直接執行狀態切換，不經過簽核。 */
public abstract class FormFixture extends PartFixture {

    @Autowired
    protected FormLifecycle lifecycle;
    @Autowired
    protected TransactionTemplate transactions;
    protected long productId;

    @BeforeEach
    protected void setUpForm() {
        productId = product(engineer);
    }

    protected static Map<String, Object> field(String label, String type, String requiredAt, Map<String, Object> options) {
        return new HashMap<>(Map.of("label", label, "dataType", type, "requiredAt", requiredAt, "options", options,
                "searchable", false));
    }

    protected static Map<String, Object> field(String label, String type) {
        return field(label, type, "OPTIONAL", Map.of());
    }

    /** 尚未發布，但已有簽核流程的單據類型。 */
    protected JsonNode newType() {
        JsonNode type = created(admin.post("/api/settings/form-types", Map.of("code", unique("T"), "name", "測試單")));
        publishFlow(type.path("id").asLong(), manual("主管", "ANY", role("RD_LEAD")));
        return type;
    }

    protected long role(String code) {
        return jdbc.sql("SELECT id FROM team_role WHERE code = ?").param(code).query(Long.class).single();
    }

    protected static Map<String, Object> manual(String name, String mode, long... roleIds) {
        return new HashMap<>(Map.of("key", unique("s"), "name", name, "kind", "MANUAL", "mode", mode, "dueDays", 3,
                "assignees", java.util.Arrays.stream(roleIds).mapToObj(r -> Map.of("teamRoleId", r)).toList()));
    }

    protected JsonNode flow(long typeId) {
        return StreamSupport.stream(admin.get("/api/settings/approval-flows").body().spliterator(), false)
                .filter(f -> f.path("typeId").asLong() == typeId).findFirst().orElseThrow();
    }

    @SafeVarargs
    protected final Response saveFlow(long typeId, Map<String, Object>... steps) {
        return admin.put("/api/settings/approval-flows/" + typeId + "/draft",
                Map.of("steps", List.of(steps), "version", flow(typeId).path("draftVersion").asInt()));
    }

    @SafeVarargs
    protected final Response tryPublishFlow(long typeId, Map<String, Object>... steps) {
        Response saved = saveFlow(typeId, steps);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        return admin.post("/api/settings/approval-flows/" + typeId + "/publish",
                Map.of("version", saved.body().path("draftVersion").asInt()));
    }

    @SafeVarargs
    protected final void publishFlow(long typeId, Map<String, Object>... steps) {
        Response r = tryPublishFlow(typeId, steps);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
    }

    protected JsonNode settings(long typeId) {
        return StreamSupport.stream(admin.get("/api/settings/form-types").body().spliterator(), false)
                .filter(t -> t.path("id").asLong() == typeId).findFirst().orElseThrow();
    }

    /** 可修改的設定內容；沒有草稿時由使用中的版本開始。 */
    protected Map<String, Object> config(JsonNode type) {
        JsonNode source = type.path("draft").isNull() ? type.path("published").path("config") : type.path("draft");
        return json.convertValue(source, new TypeReference<Map<String, Object>>() {
        });
    }

    @SuppressWarnings("unchecked")
    protected static List<Map<String, Object>> items(Map<String, Object> config, String name) {
        List<Map<String, Object>> list = new ArrayList<>((List<Map<String, Object>>) config.get(name));
        config.put(name, list);
        return list;
    }

    protected Response saveDraft(long typeId, Consumer<Map<String, Object>> change) {
        JsonNode type = settings(typeId);
        Map<String, Object> config = config(type);
        change.accept(config);
        return admin.put("/api/settings/form-types/" + typeId + "/draft",
                Map.of("config", config, "version", type.path("version").asInt()));
    }

    protected Response publish(long typeId) {
        return admin.post("/api/settings/form-types/" + typeId + "/publish",
                Map.of("version", settings(typeId).path("version").asInt()));
    }

    /** 修改設定並發布。 */
    protected void configure(long typeId, Consumer<Map<String, Object>> change) {
        Response saved = saveDraft(typeId, change);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        Response published = publish(typeId);
        assertThat(published.status()).as("%s", published.body()).isEqualTo(200);
    }

    @SafeVarargs
    protected final long publishedType(Map<String, Object>... fields) {
        long id = newType().path("id").asLong();
        configure(id, c -> items(c, "fields").addAll(List.of(fields)));
        return id;
    }

    protected String key(long typeId, String label) {
        return StreamSupport.stream(settings(typeId).path("published").path("config").path("fields").spliterator(), false)
                .filter(f -> f.path("label").asString().equals(label)).findFirst().orElseThrow().path("key").asString();
    }

    protected Response create(ApiClient by, long typeId, Map<String, String> attributes) {
        return by.post("/api/forms", Map.of("typeId", typeId, "title", "標題", "productId", productId, "attributes", attributes));
    }

    protected long createForm(long typeId) {
        return created(create(engineer, typeId, Map.of())).path("form").path("id").asLong();
    }

    protected JsonNode form(ApiClient by, long id) {
        Response r = by.get("/api/forms/" + id);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    protected Response update(ApiClient by, long id, Map<String, Object> changes) {
        Map<String, Object> body = new HashMap<>(Map.of("title", "標題", "productId", productId, "version",
                form(by, id).path("form").path("version").asInt()));
        body.putAll(changes);
        return by.put("/api/forms/" + id, body);
    }

    protected String state(long id) {
        return form(admin, id).path("form").path("stateCode").asString();
    }

    protected void fire(long id, FormEvent event) {
        transactions.executeWithoutResult(t -> lifecycle.fire(id, event, null, null, null));
    }

    protected static List<String> messages(Response r) {
        return r.body().path("errors").valueStream().map(e -> e.path("message").asString()).toList();
    }

    protected static List<String> errorFields(Response r) {
        return r.body().path("errors").valueStream().map(e -> e.path("field").asString()).toList();
    }
}
