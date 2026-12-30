package com.freeplm.approval;

import com.freeplm.integration.ProgramOutput;
import com.freeplm.integration.WorkflowProgram;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** 測試用的內建程式，依單據編號設定結果；沒有設定時丟出例外。 */
@Component
class TestProgram implements WorkflowProgram {

    static final String CODE = "TEST_PROGRAM";

    final Map<Long, ProgramResponse> responses = new ConcurrentHashMap<>();
    final Map<Long, AtomicInteger> calls = new ConcurrentHashMap<>();

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String label() {
        return "測試程式";
    }

    @Override
    public List<ProgramOutput> outputs() {
        return List.of(new ProgramOutput("cost", "預估成本", ProgramOutput.Type.NUMBER));
    }

    @Override
    public ProgramResponse run(ProgramRequest request) {
        calls.computeIfAbsent(request.formId(), k -> new AtomicInteger()).incrementAndGet();
        ProgramResponse r = responses.get(request.formId());
        if (r == null) {
            throw new IllegalStateException("測試用的錯誤");
        }
        return r;
    }
}
