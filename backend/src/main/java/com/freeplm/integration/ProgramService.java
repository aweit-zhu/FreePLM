package com.freeplm.integration;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.integration.ProgramMapper.EndpointRow;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 已登記的外部程式。金鑰儲存後不再顯示，只能更換。 */
@Service
public class ProgramService {

    /** 沒有金鑰內容，只表示已設定。 */
    record EndpointView(long id, String name, String url, int timeoutSeconds, int maxAttempts, List<ProgramOutput> outputs,
            boolean active, boolean secretConfigured, int version) {
    }

    /** available 為部署環境是否已設定主機清單與主金鑰。 */
    record ProgramSettings(boolean available, List<String> allowedHosts, List<EndpointView> programs) {
    }

    /** secret 於修改時省略代表沿用。 */
    record EndpointInput(String name, String url, String secret, int timeoutSeconds, int maxAttempts, List<ProgramOutput> outputs,
            boolean active) {
    }

    private final ProgramMapper mapper;
    private final ProgramProperties properties;
    private final SecretCipher cipher;
    private final AuditService audit;
    private final JsonMapper json;
    private final Clock clock;

    ProgramService(ProgramMapper mapper, ProgramProperties properties, SecretCipher cipher, AuditService audit, JsonMapper json,
            Clock clock) {
        this.mapper = mapper;
        this.properties = properties;
        this.cipher = cipher;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ProgramSettings settings() {
        return new ProgramSettings(properties.hasSecretKey() && !properties.allowedHosts().isEmpty(), properties.allowedHosts(),
                mapper.findAll().stream().map(this::view).toList());
    }

    @Transactional
    public EndpointView create(EndpointInput input, long actorId) {
        if (input.secret() == null) {
            throw ApiException.invalid("secret", "secret_required", "請輸入簽章金鑰");
        }
        validate(input, null);
        long id = mapper.insert(row(0, input, cipher.encrypt(input.secret()), 0), actorId);
        EndpointRow created = mapper.find(id);
        audit.record(actorId, AuditAction.CREATE, target(created), null, snapshot(created), null);
        return view(created);
    }

    @Transactional
    public EndpointView update(long id, EndpointInput input, int version, long actorId) {
        EndpointRow before = mapper.find(id);
        if (before == null) {
            throw ApiException.notFound("外部程式");
        }
        validate(input, id);
        String secret = input.secret() == null ? before.secretEncrypted() : cipher.encrypt(input.secret());
        OptimisticLock.check(mapper.update(row(id, input, secret, version), actorId));
        EndpointRow after = mapper.find(id);
        Map<String, Object> values = snapshot(after);
        if (input.secret() != null) {
            values.put("secretChanged", true);
        }
        audit.recordUpdate(actorId, target(after), snapshot(before), values);
        return view(after);
    }

    private void validate(EndpointInput input, Long id) {
        if (mapper.nameExists(input.name().strip(), id)) {
            throw ApiException.invalid("name", "duplicate_name", "已有相同名稱的外部程式");
        }
        String problem = urlProblem(input.url().strip());
        if (problem != null) {
            throw ApiException.invalid("url", "invalid_url", problem);
        }
        Set<String> keys = new HashSet<>();
        if (!input.outputs().stream().allMatch(o -> keys.add(o.key()))) {
            throw ApiException.invalid("outputs", "duplicate_output", "回傳值的代碼不能重複");
        }
    }

    /** 只能連線到部署時核准的主機，避免管理員帳號被用來探測內部網路。 */
    String urlProblem(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return "網址格式不正確";
        }
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        if (!https && !"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getFragment() != null) {
            return "請輸入 http 或 https 開頭的完整網址，且不能包含帳號密碼";
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        boolean defaultPort = uri.getPort() == -1 || uri.getPort() == (https ? 443 : 80);
        if (!properties.allowedHosts().contains(defaultPort ? host : host + ":" + uri.getPort())) {
            return "這個主機不在部署環境核准的清單（FREEPLM_PROGRAM_HOSTS）";
        }
        return null;
    }

    // ---- 供簽核使用 ----

    public record Endpoint(long id, String name, List<ProgramOutput> outputs, boolean active, int maxAttempts, int timeoutSeconds) {
    }

    public List<Endpoint> endpoints() {
        return mapper.findAll().stream().map(this::endpoint).toList();
    }

    public Endpoint endpoint(long id) {
        return endpoint(mapper.find(id));
    }

    /** 簽章與時間是否正確。 */
    public boolean verify(long endpointId, String timestamp, String signature, byte[] body) {
        return Signatures.valid(cipher.decrypt(mapper.find(endpointId).secretEncrypted()), timestamp, signature, body, clock.instant());
    }

    EndpointRow connection(long id) {
        return mapper.find(id);
    }

    String secret(EndpointRow endpoint) {
        return cipher.decrypt(endpoint.secretEncrypted());
    }

    private Endpoint endpoint(EndpointRow e) {
        return new Endpoint(e.id(), e.name(), outputs(e), e.active(), e.maxAttempts(), e.timeoutSeconds());
    }

    private EndpointRow row(long id, EndpointInput i, String secret, int version) {
        JsonNode outputs = json.valueToTree(i.outputs().stream().map(o -> new ProgramOutput(o.key(), o.label().strip(), o.type())).toList());
        return new EndpointRow(id, i.name().strip(), i.url().strip(), secret, i.timeoutSeconds(), i.maxAttempts(), outputs, i.active(),
                version);
    }

    private List<ProgramOutput> outputs(EndpointRow e) {
        return json.convertValue(e.outputs(), new TypeReference<List<ProgramOutput>>() {
        });
    }

    private EndpointView view(EndpointRow e) {
        return new EndpointView(e.id(), e.name(), e.url(), e.timeoutSeconds(), e.maxAttempts(), outputs(e), e.active(), true,
                e.version());
    }

    private static AuditService.Target target(EndpointRow e) {
        return new AuditService.Target(AuditSubject.PROGRAM, e.id(), e.name());
    }

    private Map<String, Object> snapshot(EndpointRow e) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", e.name());
        values.put("url", e.url());
        values.put("timeoutSeconds", e.timeoutSeconds());
        values.put("maxAttempts", e.maxAttempts());
        values.put("outputs", outputs(e).stream().map(o -> o.label() + "（" + o.key() + "）").toList());
        values.put("active", e.active());
        return values;
    }
}
