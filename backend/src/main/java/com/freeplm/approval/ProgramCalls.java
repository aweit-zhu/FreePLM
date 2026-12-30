package com.freeplm.approval;

import com.freeplm.approval.ApprovalEngine.Accepted;
import com.freeplm.approval.ApprovalMapper.CallRow;
import com.freeplm.approval.ApprovalMapper.StepRow;
import com.freeplm.approval.Flow.WaitMode;
import com.freeplm.common.ApiException;
import com.freeplm.integration.ProgramClient.ProgramException;
import com.freeplm.integration.ProgramClient;
import com.freeplm.integration.ProgramProperties;
import com.freeplm.integration.ProgramService;
import com.freeplm.integration.WorkflowProgram.ProgramRequest;
import com.freeplm.integration.WorkflowProgram.ProgramResponse;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 在背景執行程式關卡，並處理外部程式的回呼。執行程式時不持有資料庫交易。 */
@Component
class ProgramCalls {

    private static final Logger log = LoggerFactory.getLogger(ProgramCalls.class);
    private static final int THREADS = 4;
    private static final int BUILTIN_ATTEMPTS = 3;

    private final ApprovalMapper mapper;
    private final ApprovalEngine engine;
    private final ProgramClient client;
    private final ProgramService programs;
    private final ProgramProperties properties;
    private final JsonMapper json;
    private final ExecutorService executor = Executors.newFixedThreadPool(THREADS);
    private final Semaphore idle = new Semaphore(THREADS);

    ProgramCalls(ApprovalMapper mapper, ApprovalEngine engine, ProgramClient client, ProgramService programs,
            ProgramProperties properties, JsonMapper json) {
        this.mapper = mapper;
        this.engine = engine;
        this.client = client;
        this.programs = programs;
        this.properties = properties;
        this.json = json;
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    /** 取出到期的呼叫交給閒置的執行緒；一個程式回應緩慢時不影響其他程式。 */
    @Scheduled(fixedDelayString = "${freeplm.program.poll-interval}")
    void poll() {
        for (long id : mapper.findOverdueCalls()) {
            guarded(id, () -> engine.fail(id, "超過等待上限仍沒有收到回呼", false));
        }
        while (idle.tryAcquire()) {
            Long id = null;
            try {
                id = mapper.claimCall();
                if (id != null) {
                    long callId = id;
                    executor.execute(() -> {
                        try {
                            guarded(callId, () -> run(callId));
                        } finally {
                            idle.release();
                        }
                    });
                }
            } finally {
                if (id == null) {
                    idle.release();
                }
            }
            if (id == null) {
                return;
            }
        }
    }

    private static void guarded(long callId, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            // 呼叫紀錄沒有改變，會在延後的時間到期後重試
            log.error("處理程式呼叫 {} 時發生錯誤", callId, e);
        }
    }

    private void run(long callId) {
        CallRow call = mapper.findCall(callId);
        StepRow step = mapper.findStep(call.stepId());
        long formId = mapper.findCallOwner(callId).formId();
        ProgramRequest request = new ProgramRequest(call.correlationId(), formId, call.request());
        int maxAttempts = step.endpointId() == null ? BUILTIN_ATTEMPTS : programs.endpoint(step.endpointId()).maxAttempts();
        ProgramResponse response;
        try {
            if (step.endpointId() == null) {
                response = client.runBuiltin(step.handlerCode(), request);
            } else if (step.waitMode() == WaitMode.CALLBACK) {
                client.notify(step.endpointId(), request);
                engine.awaitCallback(callId);
                return;
            } else {
                response = client.call(step.endpointId(), request);
            }
        } catch (ProgramException | RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                // 系統停止中，重新啟動後接續
                return;
            }
            if (!(e instanceof ProgramException)) {
                log.warn("程式呼叫 {} 執行失敗", callId, e);
            }
            String error = e instanceof ProgramException || e instanceof ApiException ? e.getMessage() : "程式執行時發生錯誤";
            if (call.attempts() >= maxAttempts) {
                engine.fail(callId, error + "（已嘗試 " + call.attempts() + " 次）", false);
            } else {
                engine.scheduleRetry(callId, error, properties.retryDelay().toMillis() << (call.attempts() - 1));
            }
            return;
        }
        accept(callId, response);
    }

    /** 結果無法套用（例如核准後的動作失敗）時整筆回復，再將關卡標示為異常。 */
    private Accepted accept(long callId, ProgramResponse response) {
        try {
            return engine.accept(callId, response);
        } catch (RuntimeException e) {
            log.warn("程式呼叫 {} 的結果無法套用", callId, e);
            engine.fail(callId, "程式回傳「" + response.result().label() + "」，但後續處理失敗："
                    + (e instanceof ApiException a ? describe(a) : "系統發生錯誤"), e instanceof ApiException);
            return Accepted.APPLIED;
        }
    }

    /** 有多項原因時全部列出。 */
    private static String describe(ApiException e) {
        return e.errors().isEmpty() ? e.getMessage()
                : e.errors().stream().map(ApiException.FieldError::message).collect(Collectors.joining("；"));
    }

    /** 驗證簽章與識別碼後採用回呼的結果。重複的回呼視為成功，但只處理一次。 */
    void callback(UUID correlationId, String timestamp, String signature, byte[] body) {
        Long callId = mapper.findCallId(correlationId);
        StepRow step = callId == null ? null : mapper.findStep(mapper.findCall(callId).stepId());
        if (step == null || step.waitMode() != WaitMode.CALLBACK || step.endpointId() == null
                || !programs.verify(step.endpointId(), timestamp, signature, body) || !correlationId.toString().equals(callIdOf(body))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_signature", "簽章或識別碼不正確", java.util.List.of());
        }
        ProgramResponse response;
        try {
            response = client.parse(body);
        } catch (ProgramException e) {
            throw ApiException.invalid(null, "invalid_result", e.getMessage());
        }
        if (accept(callId, response) == Accepted.CLOSED) {
            throw ApiException.conflict("call_closed", "這個呼叫已經結束，不再接受結果");
        }
    }

    /** 識別碼也包含在簽章的內容中，避免內容被用於其他呼叫。 */
    private String callIdOf(byte[] body) {
        try {
            return json.readTree(body).path("callId").asString(null);
        } catch (JacksonException e) {
            return null;
        }
    }
}
