package com.freeplm.integration;

import com.freeplm.integration.ProgramMapper.EndpointRow;
import com.freeplm.integration.WorkflowProgram.ProgramRequest;
import com.freeplm.integration.WorkflowProgram.ProgramResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 執行內建程式，或以 HTTP 呼叫外部程式。不可在資料庫交易中使用。 */
@Component
public class ProgramClient {

    /** 沒有得到可用的結果；message 顯示給管理員。 */
    public static class ProgramException extends Exception {
        private final Integer statusCode;

        ProgramException(String message) {
            this(message, null);
        }

        ProgramException(String message, Integer statusCode) {
            super(message);
            this.statusCode = statusCode;
        }

        /** 對方回覆的 HTTP 狀態碼，沒有收到回覆時為 null。 */
        public Integer statusCode() {
            return statusCode;
        }
    }

    public record BuiltinProgram(String code, String label, String description, List<ProgramOutput> outputs) {
    }

    public static final int MAX_BODY = 1024 * 1024;
    private static final int MAX_MESSAGE = 2000;
    private static final int MAX_OUTPUTS = 50;

    private final Map<String, WorkflowProgram> programs;
    private final ProgramService service;
    private final JsonMapper json;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(Redirect.NEVER).build();

    ProgramClient(ObjectProvider<WorkflowProgram> programs, ProgramService service, JsonMapper json, Clock clock) {
        this.programs = programs.stream().collect(Collectors.toMap(WorkflowProgram::code, Function.identity()));
        this.service = service;
        this.json = json;
        this.clock = clock;
    }

    public List<BuiltinProgram> builtins() {
        return programs.values().stream().map(p -> new BuiltinProgram(p.code(), p.label(), p.description(), p.outputs()))
                .sorted(java.util.Comparator.comparing(BuiltinProgram::code)).toList();
    }

    public ProgramResponse runBuiltin(String code, ProgramRequest request) throws ProgramException {
        WorkflowProgram program = programs.get(code);
        if (program == null) {
            throw new ProgramException("沒有內建程式 " + code);
        }
        ProgramResponse response = program.run(request);
        if (response == null || response.result() == null) {
            throw new ProgramException("程式沒有回傳結果");
        }
        return response;
    }

    /** 呼叫外部程式並讀取結果。 */
    public ProgramResponse call(long endpointId, ProgramRequest request) throws ProgramException {
        return parse(send(endpointId, request).body());
    }

    /** 送出後不讀取結果；對方回覆 2xx 代表已收到，傳回狀態碼。 */
    public int notify(long endpointId, ProgramRequest request) throws ProgramException {
        return send(endpointId, request).statusCode();
    }

    private HttpResponse<byte[]> send(long endpointId, ProgramRequest request) throws ProgramException {
        EndpointRow endpoint = service.connection(endpointId);
        if (!endpoint.active()) {
            throw new ProgramException("外部程式「" + endpoint.name() + "」已停用");
        }
        String problem = service.urlProblem(endpoint.url());
        if (problem != null) {
            throw new ProgramException(problem);
        }
        byte[] body = json.writeValueAsBytes(request.payload());
        String timestamp = String.valueOf(clock.instant().getEpochSecond());
        HttpRequest http = HttpRequest.newBuilder(URI.create(endpoint.url())).POST(BodyPublishers.ofByteArray(body))
                .header("Content-Type", "application/json").header(Signatures.TIMESTAMP, timestamp)
                .header(Signatures.SIGNATURE, Signatures.sign(service.secret(endpoint), timestamp, body)).build();
        CompletableFuture<HttpResponse<byte[]>> pending = this.http.sendAsync(http, BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            // 時限包含連線與讀取內容
            response = pending.get(endpoint.timeoutSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new ProgramException("超過 " + endpoint.timeoutSeconds() + " 秒沒有回應");
        } catch (ExecutionException e) {
            throw new ProgramException("無法連線到外部程式");
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new ProgramException("系統正在停止");
        }
        if (response.statusCode() / 100 != 2) {
            throw new ProgramException("外部程式回覆錯誤（HTTP " + response.statusCode() + "）", response.statusCode());
        }
        return response;
    }

    /** 讀取結果，內容不符合約定時視為錯誤。 */
    public ProgramResponse parse(byte[] body) throws ProgramException {
        JsonNode node;
        try {
            node = body.length > MAX_BODY ? null : json.readTree(body);
        } catch (JacksonException e) {
            node = null;
        }
        if (node == null || !node.isObject()) {
            throw new ProgramException("程式回傳的內容無法識別");
        }
        ProgramResult result = null;
        for (ProgramResult r : ProgramResult.values()) {
            if (r.name().equals(node.path("result").asString(null))) {
                result = r;
            }
        }
        if (result == null) {
            throw new ProgramException("程式回傳的結果無法識別，須為 PASS、ADD_APPROVAL、RETURN 或 REJECT");
        }
        JsonNode message = node.path("message");
        JsonNode outputs = node.path("outputs");
        boolean noOutputs = outputs.isMissingNode() || outputs.isNull();
        if (!(message.isMissingNode() || message.isNull() || message.isString() && message.asString().length() <= MAX_MESSAGE)
                || !(noOutputs || outputs.isObject() && outputs.size() <= MAX_OUTPUTS)) {
            throw new ProgramException("程式回傳的說明或數值格式不正確");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        if (!noOutputs) {
            for (var e : outputs.properties()) {
                JsonNode v = e.getValue();
                if (!v.isNumber() && !v.isBoolean() && !(v.isString() && v.asString().length() <= MAX_MESSAGE)) {
                    throw new ProgramException("程式回傳的數值「" + e.getKey() + "」格式不正確");
                }
                values.put(e.getKey(), v);
            }
        }
        return new ProgramResponse(result, message.isString() && !message.asString().isBlank() ? message.asString().strip() : null, values);
    }
}
